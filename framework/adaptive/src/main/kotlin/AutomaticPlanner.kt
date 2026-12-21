package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import java.sql.SQLException
import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One recorder per source and zone. Changes are authoritative source events, not evictions. */
class AccessJournal<K : Any>(
    val source: String,
    val zone: ZoneId,
    private val clock: Clock,
    private val limit: Int = 100000,
) {
    private class Bucket<K : Any> {
        val events = ArrayList<ReplayEvent<K>>()
        val visited = hashSetOf<K>()
        var complete = true
    }

    private val buckets = mutableMapOf<YearMonth, Bucket<K>>()
    private val started = clock.instant()
    private var last = started

    init {
        require(limit > 0 && source.isNotBlank() && source.length <= 128)
    }

    @Synchronized
    private fun append(key: K, change: Boolean) {
        val now = clock.instant()
        val cycle = YearMonth.from(now.atZone(zone))
        if (now < last) {
            buckets.getOrPut(YearMonth.from(last.atZone(zone))) { Bucket() }.complete = false
            return
        }
        last = now
        buckets.keys.removeIf { it < cycle.minusMonths(1) }
        val b = buckets.getOrPut(cycle) { Bucket() }
        if (b.events.size >= limit) {
            b.complete = false
            return
        }
        val kind =
            when {
                change -> ReplayKind.CHANGE
                b.visited.add(key) -> ReplayKind.OPEN
                else -> ReplayKind.READ
            }
        b.events.add(ReplayEvent(key, now, kind))
    }

    fun changed(key: K) = append(key, true)

    fun <V : Any> observe(cache: Cache<K, V>): Cache<K, V> =
        object : Cache<K, V> by cache {
            override suspend fun get(key: K): V = read(key).value

            override suspend fun read(key: K): Snapshot<V> {
                currentCoroutineContext().ensureActive()
                append(key, false)
                return cache.read(key)
            }
        }

    @JvmName("closedSnapshot")
    @Synchronized
    internal fun snapshot(cycle: YearMonth): List<ReplayEvent<K>>? {
        val now = clock.instant()
        if (
            now < last ||
                cycle != YearMonth.from(now.atZone(zone)).minusMonths(1) ||
                started > cycle.atDay(1).atStartOfDay(zone).toInstant()
        )
            return null
        last = now
        val bucket = buckets[cycle] ?: return emptyList()
        return if (bucket.complete) bucket.events.toList() else null
    }

    @JvmName("journalTime") internal fun now(): Instant = clock.instant()
}

fun interface DecisionObserver {
    fun committed(state: ProfileState, previous: PrefetchProfile, report: ReplayReport?)
}

/**
 * One coordinator per journal. Host supplies immutable forecasts and verifies change-feed coverage.
 */
class AutomaticPlanner<K : Any>(
    private val journal: AccessJournal<K>,
    private val store: ProfileStore,
    private val guard: SourceGuard,
    private val partition: (K) -> String,
    private val forecasts: (YearMonth) -> List<TimingRequest<K, String>>,
    private val complete: (YearMonth) -> Boolean,
    private val push: Boolean,
    private val repeatStaleCeiling: Double = guard.staleCeiling,
    private val observer: DecisionObserver = DecisionObserver { _, _, _ -> },
    private val online: () -> Boolean = { true },
    private val replay: PairedReplay<K> = PairedReplay(partition),
) {
    private val lock = Mutex()
    private val source = journal.source
    private val zone = journal.zone

    init {
        require(repeatStaleCeiling in 0.0..1.0)
    }

    private fun validate(batch: List<TimingRequest<K, String>>, cycle: YearMonth) {
        require(
            batch.all {
                partition(it.key) == source &&
                    it.history.segment.partition == source &&
                    it.history.segment.zone == zone &&
                    YearMonth.from(it.anchor) == cycle
            }
        )
    }

    suspend fun evaluate(): ProfileState =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val now = journal.now()
                val cycle = YearMonth.from(now.atZone(zone)).minusMonths(1)
                val previous = store.latest(source, zone)
                if (previous != null && previous.cycle >= cycle) return@withLock previous
                val prior =
                    previous?.takeIf { it.cycle == cycle.minusMonths(1) }?.profile
                        ?: PrefetchProfile.DEMAND
                val events = journal.snapshot(cycle)
                val report =
                    if (events == null || !complete(cycle)) null
                    else {
                        val requests = forecasts(cycle).toList()
                        validate(requests, cycle)
                        val keys = requests.mapTo(hashSetOf()) { it.key }
                        if (requests.isEmpty() || events.any { it.key !in keys }) null
                        else replay.evaluate(requests, events, guard.policy, now, push)
                    }
                val state =
                    guard.cycleDecision(source, zone, repeatStaleCeiling, cycle, now, prior, report)
                currentCoroutineContext().ensureActive()
                if (store.advance(state)) {
                    try {
                        observer.committed(state, prior, report)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        /* The committed state remains authoritative. */
                    }
                    state
                } else checkNotNull(store.latest(source, zone))
            }
        }

    /** Poll immediately and then on a fixed delay. Transient failures leave the cycle retryable. */
    fun start(
        scope: CoroutineScope,
        interval: Duration = Duration.ofHours(1),
        onFailure: (Exception) -> Unit,
    ): Job {
        val millis = interval.toMillis()
        require(millis > 0)
        return scope.launch {
            while (isActive) {
                try {
                    evaluate()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onFailure(e)
                }
                delay(millis)
            }
        }
    }

    /**
     * Apply only the persisted profile for this month. Never bypass a missing or unavailable store.
     */
    suspend fun jobs(requests: List<TimingRequest<K, String>>): List<Preparation<K>> =
        withContext(Dispatchers.IO) {
            if (!online()) return@withContext emptyList()
            val state =
                try {
                    store.latest(source, zone)
                } catch (_: SQLException) {
                    null
                }
            val now = journal.now()
            if (state != null) require(state.source == source && state.zone == zone)
            val profile = state?.active(now, guard) ?: PrefetchProfile.DEMAND
            if (profile == PrefetchProfile.DEMAND) return@withContext emptyList()
            val month = YearMonth.from(now.atZone(zone))
            validate(requests, month)
            if (
                requests
                    .map { it.history }
                    .distinct()
                    .any { history ->
                        history.rows.none { row ->
                            row.finalizedAt <= now &&
                                YearMonth.from(row.anchor) < month &&
                                YearMonth.from(row.anchor) >=
                                    month.minusMonths(guard.policy.historyMonths.toLong())
                        }
                    }
            )
                return@withContext emptyList()
            PrefetchPlanner<K, String, String>(partition, { it })
                .plan(requests, mapOf(source to guard.policy.forProfile(profile)), now)
                .mapNotNull { it.job }
        }
}

internal fun SourceGuard.cycleDecision(
    source: String,
    zone: ZoneId,
    repeatStaleCeiling: Double,
    cycle: YearMonth,
    now: Instant,
    prior: PrefetchProfile,
    report: ReplayReport?,
): ProfileState {
    val excluded = mutableSetOf<PrefetchProfile>()
    val trial = report?.trial
    if (trial != null) {
        fun checkRepeats(profile: PrefetchProfile, counts: ReplayCounts) {
            val repeats = counts.reads - trial.visits
            if (
                repeats > 0 &&
                    (counts.staleReads - counts.openings.stale).toDouble() / repeats >
                        repeatStaleCeiling
            )
                excluded.add(profile)
        }
        checkRepeats(PrefetchProfile.ECONOMY, report.economy)
        checkRepeats(PrefetchProfile.COVERAGE, report.coverage)
    }
    val baseline = choose(now, trial, prior)
    val selected = selectProfile(now, trial, prior, true, excluded)
    val cause =
        when {
            report == null -> DecisionCause.INCOMPLETE
            baseline.profile in excluded || prior in excluded -> DecisionCause.REPEAT_STALE
            selected.reason == GuardReason.SELECTED -> DecisionCause.SELECTED
            selected.reason == GuardReason.RETAINED -> DecisionCause.RETAINED
            selected.reason == GuardReason.INSUFFICIENT -> DecisionCause.INSUFFICIENT
            else -> DecisionCause.QUALITY
        }
    return ProfileState(source, zone, cycle, selected.profile, cause)
}
