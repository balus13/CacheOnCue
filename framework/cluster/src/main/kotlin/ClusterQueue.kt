package io.github.balus13.cacheoncue.cluster

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.scheduler.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.*
import java.time.*
import java.util.UUID
import javax.sql.DataSource

internal fun Instant.seconds() =
    BigDecimal.valueOf(epochSecond).add(BigDecimal.valueOf(nano.toLong(), 9))

internal fun BigDecimal.instant(): Instant {
    val seconds = setScale(0, RoundingMode.FLOOR)
    return Instant.ofEpochSecond(
        seconds.longValueExact(),
        subtract(seconds).movePointRight(9).longValueExact(),
    )
}

internal fun identifier(id: String) {
    require(id.length in 1..256 && id.all { it.code in 33..126 })
}

data class ClusterPolicy(
    val source: SourcePolicy = SourcePolicy(),
    val lease: Duration = Duration.ofSeconds(60),
) {
    init {
        require(lease in Duration.ofSeconds(1)..Duration.ofHours(1))
        for (d in listOf(lease, source.initialRetry, source.maxRetry, source.cooldown)) require(
            d == Duration.ofMillis(d.toMillis())
        )
    }

    internal fun signature() =
        listOf(
                source.parallelism,
                source.maxAttempts,
                source.initialRetry.toMillis(),
                source.maxRetry.toMillis(),
                source.cooldown.toMillis(),
                lease.toMillis(),
            )
            .joinToString("/")

    internal fun delay(attempt: Int): Duration {
        require(attempt in 1..source.maxAttempts)
        var d = source.initialRetry
        repeat(attempt - 1) { d = minOf(source.maxRetry, d.multipliedBy(2)) }
        return d
    }
}

class Claim
internal constructor(
    val work: Work,
    val attempt: Int,
    internal val id: Long,
    internal val token: UUID,
)

data class QueueCounts(
    val waiting: Long,
    val leased: Long,
    val succeeded: Long,
    val failed: Long,
    val expired: Long,
    val attempts: Long,
)

/** One coordination domain per namespace and backend. All methods use blocking JDBC. */
class ClusterQueue(
    private val pool: DataSource,
    private val namespace: String,
    val source: String,
    val policy: ClusterPolicy = ClusterPolicy(),
) {
    init {
        identifier(namespace)
        identifier(source)
        require(source.length <= 128)
    }

    private fun <T> transaction(block: Connection.() -> T): T =
        pool.connection.use { c ->
            check(c.autoCommit)
            c.transactionIsolation = Connection.TRANSACTION_READ_COMMITTED
            c.autoCommit = false
            try {
                c.createStatement().use {
                    it.execute("SET LOCAL lock_timeout='3s'")
                    it.execute("SET LOCAL statement_timeout='10s'")
                }
                val result = c.block()
                c.commit()
                result
            } catch (t: Throwable) {
                try {
                    c.rollback()
                } catch (e: SQLException) {
                    t.addSuppressed(e)
                }
                throw t
            }
        }

    private fun <T> Connection.bound(query: String, block: PreparedStatement.() -> T): T =
        prepareStatement(query).use { stmt ->
            stmt.setString(1, namespace)
            stmt.setString(2, source)
            stmt.block()
        }

    fun install() = transaction {
        createStatement().use { stmt ->
            stmt.execute(
                """CREATE TABLE IF NOT EXISTS coc_sources_v1(
                ns text NOT NULL, backend text NOT NULL, config text NOT NULL,
                paused numeric NOT NULL DEFAULT 0, PRIMARY KEY(ns,backend))"""
            )
            stmt.execute(
                """CREATE TABLE IF NOT EXISTS coc_jobs_v1(
                id bigserial PRIMARY KEY, ns text NOT NULL, backend text NOT NULL, item text NOT NULL,
                tier text NOT NULL, due numeric NOT NULL, deadline numeric NOT NULL, ready numeric NOT NULL,
                state text NOT NULL DEFAULT 'waiting', attempts integer NOT NULL DEFAULT 0,
                token uuid, until_at numeric, FOREIGN KEY(ns,backend) REFERENCES coc_sources_v1,
                UNIQUE(ns,backend,item,tier,due,deadline))"""
            )
            stmt.execute(
                "CREATE INDEX IF NOT EXISTS coc_ready_v1 ON coc_jobs_v1(ns,backend,state,ready,deadline)"
            )
            stmt.execute(
                "CREATE INDEX IF NOT EXISTS coc_deadline_v1 ON coc_jobs_v1(ns,backend,deadline) WHERE state='waiting'"
            )
            stmt.execute(
                "CREATE INDEX IF NOT EXISTS coc_active_v1 ON coc_jobs_v1(ns,backend,until_at) WHERE state='leased'"
            )
        }
        bound(
            "INSERT INTO coc_sources_v1(ns,backend,config) VALUES(?,?,?) ON CONFLICT DO NOTHING"
        ) {
            setString(3, policy.signature())
            executeUpdate()
        }
        gate()
        Unit
    }

    private fun Connection.gate(): Instant =
        bound("SELECT config,paused FROM coc_sources_v1 WHERE ns=? AND backend=? FOR UPDATE") {
            executeQuery().use { row ->
                check(row.next()) { "Install source before use" }
                check(row.getString(1) == policy.signature()) { "Source policy mismatch" }
                row.getBigDecimal(2).instant()
            }
        }

    private fun Connection.now() =
        createStatement().use { stmt ->
            stmt.executeQuery("SELECT EXTRACT(EPOCH FROM clock_timestamp())").use {
                it.next()
                it.getBigDecimal(1).instant()
            }
        }

    fun enqueue(jobs: Collection<Preparation<String>>): Int = transaction {
        require(jobs.size <= 10000)
        gate()
        bound(
            """INSERT INTO coc_jobs_v1(ns,backend,item,tier,due,deadline,ready)
            VALUES(?,?,?,?,?,?,?) ON CONFLICT DO NOTHING"""
        ) {
            for (job in jobs) {
                identifier(job.key)
                setString(3, job.key)
                setString(4, job.tier.name)
                setBigDecimal(5, job.due.seconds())
                setBigDecimal(6, job.deadline.seconds())
                setBigDecimal(7, job.due.seconds())
                addBatch()
            }
            val counts = executeBatch()
            check(counts.all { it in 0..1 }) {
                "Disable JDBC batch rewriting for exact admission counts"
            }
            counts.sum()
        }
    }

    private fun Connection.recover(now: Instant) {
        prepareStatement(
                """UPDATE coc_jobs_v1 SET token=NULL,until_at=NULL,
            state=CASE WHEN deadline<=? THEN 'expired' WHEN attempts>=? THEN 'failed' ELSE 'waiting' END
            WHERE ns=? AND backend=? AND ((state='leased' AND until_at<=?) OR (state='waiting' AND deadline<=?))"""
            )
            .use { stmt ->
                with(stmt) {
                    setBigDecimal(1, now.seconds())
                    setInt(2, policy.source.maxAttempts)
                    setString(3, namespace)
                    setString(4, source)
                    setBigDecimal(5, now.seconds())
                    setBigDecimal(6, now.seconds())
                    executeUpdate()
                }
            }
    }

    fun claim(): Claim? = transaction {
        val paused = gate()
        val now = now()
        recover(now)
        if (paused > now) return@transaction null
        val active =
            bound("SELECT count(*) FROM coc_jobs_v1 WHERE ns=? AND backend=? AND state='leased'") {
                executeQuery().use {
                    it.next()
                    it.getInt(1)
                }
            }
        if (active >= policy.source.parallelism) return@transaction null
        val token = UUID.randomUUID()
        bound(
            """WITH candidate AS (
            SELECT id FROM coc_jobs_v1 WHERE ns=? AND backend=? AND state='waiting'
            AND ready<=? AND deadline>? ORDER BY ready,deadline,id LIMIT 1 FOR UPDATE SKIP LOCKED)
            UPDATE coc_jobs_v1 AS j SET state='leased', attempts=attempts+1,token=?,until_at=?
            FROM candidate WHERE j.id=candidate.id RETURNING j.id,item,tier,due,deadline,attempts"""
        ) {
            setBigDecimal(3, now.seconds())
            setBigDecimal(4, now.seconds())
            setObject(5, token)
            setBigDecimal(6, now.plus(policy.lease).seconds())
            executeQuery().use { rows ->
                if (!rows.next()) return@use null
                val job =
                    Preparation(
                        rows.getString(2),
                        Tier.valueOf(rows.getString(3)),
                        rows.getBigDecimal(4).instant(),
                        rows.getBigDecimal(5).instant(),
                    )
                Claim(Work(source, job), rows.getInt(6), rows.getLong(1), token)
            }
        }
    }

    private fun Connection.change(
        claim: Claim,
        now: Instant,
        state: String,
        due: Instant,
        until: Instant?,
    ): Boolean =
        prepareStatement(
                """UPDATE coc_jobs_v1 SET state=?,ready=?,until_at=?,token=?
            WHERE ns=? AND backend=? AND id=? AND token=? AND state='leased' AND until_at>?"""
            )
            .use {
                it.setString(1, state)
                it.setBigDecimal(2, due.seconds())
                it.setBigDecimal(3, until?.seconds())
                it.setObject(4, if (until == null) null else claim.token)
                it.setString(5, namespace)
                it.setString(6, source)
                it.setLong(7, claim.id)
                it.setObject(8, claim.token)
                it.setBigDecimal(9, now.seconds())
                it.executeUpdate() == 1
            }

    fun renew(claim: Claim): Boolean = transaction {
        gate()
        val now = now()
        change(claim, now, "leased", claim.work.job.due, now.plus(policy.lease))
    }

    fun complete(claim: Claim, outcome: Outcome): Boolean = transaction {
        gate()
        val now = now()
        val retry = now.plus(policy.delay(claim.attempt))
        val state =
            when {
                outcome == Outcome.SUCCESS -> "succeeded"
                outcome == Outcome.REJECTED || claim.attempt >= policy.source.maxAttempts ->
                    "failed"
                retry >= claim.work.job.deadline -> "expired"
                else -> "waiting"
            }
        if (!change(claim, now, state, retry, null)) return@transaction false
        if (outcome == Outcome.OVERLOADED) {
            prepareStatement(
                    "UPDATE coc_sources_v1 SET paused=GREATEST(paused,EXTRACT(EPOCH FROM clock_timestamp())+?::numeric) WHERE ns=? AND backend=?"
                )
                .use { stmt ->
                    with(stmt) {
                        setBigDecimal(1, BigDecimal.valueOf(policy.source.cooldown.toMillis(), 3))
                        setString(2, namespace)
                        setString(3, source)
                        executeUpdate()
                    }
                }
        }
        true
    }

    /** Delete a bounded number of terminal identities after their windows close. */
    fun prune(limit: Int = 1000): Int = transaction {
        require(limit in 1..10000)
        gate()
        bound(
            """DELETE FROM coc_jobs_v1 WHERE id IN (
            SELECT id FROM coc_jobs_v1 WHERE ns=? AND backend=? AND deadline<=?
            AND state IN ('succeeded','failed','expired') ORDER BY deadline,id LIMIT ?)"""
        ) {
            setBigDecimal(3, now().seconds())
            setInt(4, limit)
            executeUpdate()
        }
    }

    fun counts(): QueueCounts = transaction {
        gate()
        recover(now())
        bound(
            """SELECT count(*) FILTER(WHERE state='waiting'),count(*) FILTER(WHERE state='leased'),
            count(*) FILTER(WHERE state='succeeded'), count(*) FILTER(WHERE state='failed'),
            count(*) FILTER(WHERE state='expired'),coalesce(sum(attempts),0) FROM coc_jobs_v1 WHERE ns=? AND backend=?"""
        ) {
            executeQuery().use { r ->
                r.next()
                QueueCounts(
                    r.getLong(1),
                    r.getLong(2),
                    r.getLong(3),
                    r.getLong(4),
                    r.getLong(5),
                    r.getLong(6),
                )
            }
        }
    }
}
