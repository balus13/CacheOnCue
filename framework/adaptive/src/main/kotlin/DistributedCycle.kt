package io.github.balus13.cacheoncue.adaptive

import java.sql.*
import java.time.*
import java.util.UUID
import javax.sql.DataSource
import kotlinx.coroutines.*

/** The producer must reuse the same event ID across retries and replicas. */
class JournalEvent(val id: UUID, val key: String, val at: Instant, val change: Boolean = false) {
    init {
        require(key.length in 1..128 && key.isNotBlank())
    }
}

/** One immutable routing contract per source, local month and deployment. */
class CycleLayout(
    val namespace: String,
    val source: String,
    val zone: ZoneId,
    val month: YearMonth,
    writers: Set<String>,
    val shards: Int,
    val revision: String,
) {
    val writers: Set<String> = java.util.Collections.unmodifiableSet(writers.toSortedSet())
    val start: Instant = month.atDay(1).atStartOfDay(zone).toInstant()
    val end: Instant = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()

    init {
        require(shards in 1..4096 && writers.size in 1..256)
        require(
            (writers + listOf(namespace, source, zone.id, revision)).all {
                it.isNotBlank() && it.length <= 128
            }
        )
    }

    fun shard(key: String): Int = Math.floorMod(key.hashCode(), shards)

    /** Allocate disjoint shares including any remainder. */
    fun policy(base: TimingPolicy, index: Int): TimingPolicy {
        require(index in 0 until shards)
        fun share(n: Int) = n / shards + if (index < n % shards) 1 else 0
        return base.copy(budget = share(base.budget), hourlyBudget = share(base.hourlyBudget))
    }
}

class CycleResult(val state: ProfileState, val report: ReplayReport, val committed: Boolean)

/**
 * Install once with migration privileges. All other operations use caller-managed JDBC timeouts.
 */
class DistributedCycle(
    private val pool: DataSource,
    private val layout: CycleLayout,
    guard: SourceGuard,
    private val push: Boolean,
    private val repeatStaleCeiling: Double = guard.staleCeiling,
    private val pageSize: Int = 2048,
    private val observer: DecisionObserver = DecisionObserver { _, _, _ -> },
) {
    private val guard =
        guard.copy(
            policy =
                guard.policy.copy(
                    allowedHours = guard.policy.allowedHours.toSet(),
                    leads = guard.policy.leads.toList(),
                )
        )
    private val profiles = PostgresProfiles(pool, layout.namespace)
    private val manifest =
        listOf(
                layout.revision,
                layout.shards.toString(),
                push.toString(),
                repeatStaleCeiling.toString(),
                guard
                    .copy(
                        policy =
                            guard.policy.copy(
                                allowedHours = guard.policy.allowedHours.toSortedSet()
                            )
                    )
                    .toString(),
                *layout.writers.toTypedArray(),
            )
            .joinToString("") { "${it.length}:$it" }

    init {
        require(pageSize in 1..10000 && repeatStaleCeiling in 0.0..1.0)
    }

    private inline fun <T> transaction(action: (Connection) -> T): T =
        pool.connection.use { db ->
            require(db.autoCommit)
            db.autoCommit = false
            try {
                val result = action(db)
                db.commit()
                result
            } catch (error: Throwable) {
                try {
                    db.rollback()
                } catch (rollback: SQLException) {
                    error.addSuppressed(rollback)
                }
                throw error
            }
        }

    fun initialize() {
        profiles.initialize()
        transaction { db ->
            db.createStatement().use { s ->
                s.execute(
                    """CREATE TABLE IF NOT EXISTS coc_cycle_v1(
                    id bigserial PRIMARY KEY, scope varchar(128) NOT NULL, source_id varchar(128) NOT NULL,
                    zone_id varchar(128) NOT NULL, cycle date NOT NULL, manifest text NOT NULL,
                    UNIQUE(scope,source_id,zone_id,cycle))"""
                )
                s.execute(
                    """CREATE TABLE IF NOT EXISTS coc_writer_v1(
                    cycle_id bigint REFERENCES coc_cycle_v1, writer varchar(128), closed boolean NOT NULL DEFAULT false,
                    PRIMARY KEY(cycle_id,writer))"""
                )
                s.execute(
                    """CREATE TABLE IF NOT EXISTS coc_event_v1(
                    cycle_id bigint REFERENCES coc_cycle_v1, event_id uuid, shard int NOT NULL, item varchar(128) NOT NULL,
                    sec bigint NOT NULL, nano int NOT NULL, is_read boolean NOT NULL, PRIMARY KEY(cycle_id,event_id))"""
                )
                s.execute(
                    """CREATE INDEX IF NOT EXISTS coc_replay_v1 ON coc_event_v1(cycle_id,shard,sec,nano,is_read,event_id)"""
                )
                s.execute(
                    """CREATE TABLE IF NOT EXISTS coc_work_v1(
                    cycle_id bigint REFERENCES coc_cycle_v1, shard int, counts integer[], PRIMARY KEY(cycle_id,shard))"""
                )
            }
            db.prepareStatement(
                    "INSERT INTO coc_cycle_v1(scope,source_id,zone_id,cycle,manifest) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING"
                )
                .use {
                    bind(it)
                    it.setString(5, manifest)
                    it.executeUpdate()
                }
            val id = identify(db)
            db.prepareStatement(
                    "INSERT INTO coc_writer_v1(cycle_id,writer) VALUES (?,?) ON CONFLICT DO NOTHING"
                )
                .use { q ->
                    for (writer in layout.writers) {
                        q.setLong(1, id)
                        q.setString(2, writer)
                        q.addBatch()
                    }
                    q.executeBatch()
                }
            db.prepareStatement(
                    "INSERT INTO coc_work_v1(cycle_id,shard) SELECT ?,generate_series(0,?) ON CONFLICT DO NOTHING"
                )
                .use {
                    it.setLong(1, id)
                    it.setInt(2, layout.shards - 1)
                    it.executeUpdate()
                }
        }
    }

    private fun bind(q: PreparedStatement) {
        q.setString(1, layout.namespace)
        q.setString(2, layout.source)
        q.setString(3, layout.zone.id)
        q.setObject(4, layout.month.atDay(1))
    }

    private fun identify(db: Connection): Long =
        db.prepareStatement(
                "SELECT id,manifest FROM coc_cycle_v1 WHERE scope=? AND source_id=? AND zone_id=? AND cycle=?"
            )
            .use { q ->
                bind(q)
                q.executeQuery().use { r ->
                    check(r.next() && r.getString(2) == manifest) {
                        "Missing cycle or incompatible configuration"
                    }
                    r.getLong(1)
                }
            }

    /** Bounded batch, all or nothing. Concurrent duplicate delivery is harmless. */
    fun append(writer: String, events: List<JournalEvent>) {
        require(writer in layout.writers && events.size in 1..10000)
        val unique = events.associateBy { it.id }
        for (e in events) {
            val last = unique.getValue(e.id)
            require(e.at >= layout.start && e.at < layout.end)
            require(e.key == last.key && e.at == last.at && e.change == last.change)
        }
        transaction { db ->
            val id = identify(db)
            db.prepareStatement(
                    "SELECT closed FROM coc_writer_v1 WHERE cycle_id=? AND writer=? FOR SHARE"
                )
                .use { q ->
                    q.setLong(1, id)
                    q.setString(2, writer)
                    q.executeQuery().use {
                        check(it.next() && !it.getBoolean(1)) { "Writer already closed" }
                    }
                }
            db.prepareStatement(
                    """INSERT INTO coc_event_v1(cycle_id,event_id,shard,item,sec,nano,is_read)
                VALUES (?,?,?,?,?,?,?) ON CONFLICT (cycle_id,event_id) DO UPDATE SET item=excluded.item
                WHERE (coc_event_v1.item,coc_event_v1.sec,coc_event_v1.nano,coc_event_v1.is_read)
                =(excluded.item,excluded.sec,excluded.nano,excluded.is_read)"""
                )
                .use { q ->
                    for (e in unique.values.sortedBy { it.id }) {
                        q.setLong(1, id)
                        q.setObject(2, e.id)
                        q.setInt(3, layout.shard(e.key))
                        q.setString(4, e.key)
                        q.setLong(5, e.at.epochSecond)
                        q.setInt(6, e.at.nano)
                        q.setBoolean(7, !e.change)
                        q.addBatch()
                    }
                    check(q.executeBatch().all { it == 1 }) {
                        "Conflicting event or unavailable per-row counts"
                    }
                }
        }
    }

    fun closeWriter(writer: String, now: Instant) {
        require(writer in layout.writers && now >= layout.end)
        transaction { db ->
            val id = identify(db)
            db.prepareStatement(
                    "UPDATE coc_writer_v1 SET closed=true WHERE cycle_id=? AND writer=?"
                )
                .use {
                    it.setLong(1, id)
                    it.setString(2, writer)
                    check(it.executeUpdate() == 1)
                }
        }
    }

    private fun ready(db: Connection, id: Long): Boolean =
        db.prepareStatement("SELECT count(*) FROM coc_writer_v1 WHERE cycle_id=? AND closed").use {
            it.setLong(1, id)
            it.executeQuery().use { r -> r.next() && r.getInt(1) == layout.writers.size }
        }

    private fun trace(db: Connection, id: Long, index: Int): Sequence<ReplayEvent<String>> =
        sequence {
            val opened = hashSetOf<String>()
            var sec = layout.start.epochSecond
            var nano = -1
            var read = false
            var token = UUID(0, 0)
            while (true) {
                val batch = ArrayList<ReplayEvent<String>>()
                db.prepareStatement(
                        """SELECT sec,nano,is_read,event_id,item FROM coc_event_v1
                WHERE cycle_id=? AND shard=? AND (sec,nano,is_read,event_id)>(?,?,?,?)
                ORDER BY sec,nano,is_read,event_id LIMIT ?"""
                    )
                    .use { q ->
                        q.setLong(1, id)
                        q.setInt(2, index)
                        q.setLong(3, sec)
                        q.setInt(4, nano)
                        q.setBoolean(5, read)
                        q.setObject(6, token)
                        q.setInt(7, pageSize)
                        q.executeQuery().use { r ->
                            while (r.next()) {
                                sec = r.getLong(1)
                                nano = r.getInt(2)
                                read = r.getBoolean(3)
                                token = r.getObject(4, UUID::class.java)
                                val key = r.getString(5)
                                val kind =
                                    when {
                                        !read -> ReplayKind.CHANGE
                                        opened.add(key) -> ReplayKind.OPEN
                                        else -> ReplayKind.READ
                                    }
                                batch.add(
                                    ReplayEvent(
                                        key,
                                        Instant.ofEpochSecond(sec, nano.toLong()),
                                        kind,
                                    )
                                )
                            }
                        }
                    }
                yieldAll(batch)
                if (batch.size < pageSize) break
            }
        }

    /** Each transaction owns at most one shard. A failed worker leaves its shard retryable. */
    suspend fun work(now: Instant, forecasts: (Int) -> List<TimingRequest<String, String>>): Int? =
        withContext(Dispatchers.IO) {
            require(now >= layout.end)
            transaction { db ->
                val id = identify(db)
                if (!ready(db, id)) return@transaction null
                val index =
                    db.prepareStatement(
                            "SELECT shard FROM coc_work_v1 WHERE cycle_id=? AND counts IS NULL ORDER BY shard LIMIT 1 FOR UPDATE SKIP LOCKED"
                        )
                        .use {
                            it.setLong(1, id)
                            it.executeQuery().use { r -> if (r.next()) r.getInt(1) else null }
                        } ?: return@transaction null
                val requests = forecasts(index).toList()
                require(
                    requests.all {
                        layout.shard(it.key) == index &&
                            it.history.segment.zone == layout.zone &&
                            YearMonth.from(it.anchor) == layout.month
                    }
                )
                val events = trace(db, id, index)
                val counts =
                    if (requests.isEmpty()) {
                        require(events.none()) { "Missing forecasts" }
                        IntArray(15)
                    } else {
                        val report =
                            PairedReplay<String>({ layout.source })
                                .evaluateOrdered(
                                    requests,
                                    events,
                                    layout.policy(guard.policy, index),
                                    now,
                                    push,
                                )
                        report.toCounts()
                    }
                currentCoroutineContext().ensureActive()
                db.prepareStatement("UPDATE coc_work_v1 SET counts=? WHERE cycle_id=? AND shard=?")
                    .use {
                        it.setArray(1, db.createArrayOf("integer", counts.toTypedArray()))
                        it.setLong(2, id)
                        it.setInt(3, index)
                        check(it.executeUpdate() == 1)
                    }
                index
            }
        }

    /** Wait for all writers and outstanding workers. Cancel the caller to stop polling. */
    suspend fun runWorker(
        clock: Clock,
        forecasts: (Int) -> List<TimingRequest<String, String>>,
        poll: Duration = Duration.ofSeconds(5),
    ): CycleResult {
        val millis = poll.toMillis()
        require(millis > 0)
        while (true) {
            currentCoroutineContext().ensureActive()
            val now = clock.instant()
            if (now >= layout.end) {
                if (work(now, forecasts) != null) continue
                finish(now)?.let {
                    return it
                }
            }
            delay(millis)
        }
    }

    suspend fun finish(now: Instant): CycleResult? =
        withContext(Dispatchers.IO) {
            require(now >= layout.end)
            val total = IntArray(15)
            val complete = transaction { db ->
                val id = identify(db)
                db.prepareStatement(
                        "SELECT counts FROM coc_work_v1 WHERE cycle_id=? AND counts IS NOT NULL"
                    )
                    .use {
                        it.setLong(1, id)
                        it.executeQuery().use { rows ->
                            var n = 0
                            while (rows.next()) {
                                val counts = rows.getArray(1).array as Array<*>
                                require(counts.size == total.size)
                                for (i in total.indices) total[i] =
                                    Math.addExact(total[i], counts[i] as Int)
                                n++
                            }
                            n == layout.shards
                        }
                    }
            }
            if (!complete) return@withContext null
            val report = total.report(layout.source, layout.end)
            val previous = profiles.latest(layout.source, layout.zone)
            val prior =
                previous?.takeIf { it.cycle == layout.month.minusMonths(1) }?.profile
                    ?: PrefetchProfile.DEMAND
            val state =
                guard.cycleDecision(
                    layout.source,
                    layout.zone,
                    repeatStaleCeiling,
                    layout.month,
                    now,
                    prior,
                    report,
                )
            currentCoroutineContext().ensureActive()
            if (profiles.advance(state)) {
                try {
                    observer.committed(state, prior, report)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    /* A committed decision remains valid. */
                }
                CycleResult(state, report, true)
            } else {
                val winner = checkNotNull(profiles.latest(layout.source, layout.zone))
                check(winner.cycle == layout.month) { "A newer cycle has already committed" }
                CycleResult(winner, report, false)
            }
        }
}

private fun ReplayReport.toCounts(): IntArray {
    fun row(c: ReplayCounts) =
        intArrayOf(
            c.openings.fresh,
            c.openings.stale,
            c.openings.calls,
            c.reads,
            c.staleReads,
            c.foreground,
            c.preparations,
        )
    return intArrayOf(trial?.visits ?: 0) + row(economy) + row(coverage)
}

private fun IntArray.report(source: String, end: Instant): ReplayReport {
    fun row(i: Int) =
        ReplayCounts(
            ProfileOutcome(this[i], this[i + 1], this[i + 2]),
            this[i + 3],
            this[i + 4],
            this[i + 5],
            this[i + 6],
            this[i + 2] - this[i + 5] - this[i + 6],
        )
    val a = row(1)
    val b = row(8)
    val trial = if (this[0] == 0) null else TrialPair(source, end, this[0], a.openings, b.openings)
    return ReplayReport(trial, a, b)
}
