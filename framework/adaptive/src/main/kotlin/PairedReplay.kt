package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import java.time.*
import kotlinx.coroutines.*

enum class ReplayKind {
    CHANGE,
    OPEN,
    READ,
}

/** Each CHANGE advances the simulated source version. Do not include account payloads. */
class ReplayEvent<K : Any>(val key: K, val at: Instant, val kind: ReplayKind)

data class ReplayCounts(
    val openings: ProfileOutcome,
    val reads: Int,
    val staleReads: Int,
    val foreground: Int,
    val preparations: Int,
    val background: Int,
)

class ReplayReport
internal constructor(val trial: TrialPair?, val economy: ReplayCounts, val coverage: ReplayCounts)

internal fun TimingPolicy.forProfile(profile: PrefetchProfile): TimingPolicy {
    if (profile == PrefetchProfile.ECONOMY) return this
    require(profile == PrefetchProfile.COVERAGE)
    val template = TimingPolicy.coverage(budget)
    return copy(minimumValue = template.minimumValue, refreshCost = template.refreshCost)
}

private class ReplayClock(var now: Instant) : Clock() {
    override fun instant() = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
}

/**
 * Evaluate a closed source-month in isolation. The host attests trace completeness and supplies the
 * raw forecasts available at month start. This class never calls a production data source.
 */
class PairedReplay<K : Any>(
    private val partition: (K) -> String,
    private val capacity: Int = 1024,
    private val hotCapacity: Int = 128,
) {
    init {
        require(capacity > 0 && hotCapacity in 0..capacity)
    }

    suspend fun evaluate(
        requests: List<TimingRequest<K, String>>,
        events: List<ReplayEvent<K>>,
        policy: TimingPolicy,
        cutoff: Instant,
        push: Boolean,
    ): ReplayReport {
        val order = requests.mapIndexed { i, r -> r.key to i }.toMap()
        val sorted = events.sortedWith(compareBy({ it.at }, { it.kind.ordinal }, { order[it.key] }))
        return evaluateOrdered(requests, sorted.asSequence(), policy, cutoff, push)
    }

    /** The caller supplies a repeatable immutable trace sorted by event time and kind. */
    @JvmName("evaluateOrdered")
    internal suspend fun evaluateOrdered(
        requests: List<TimingRequest<K, String>>,
        trace: Sequence<ReplayEvent<K>>,
        policy: TimingPolicy,
        cutoff: Instant,
        push: Boolean,
    ): ReplayReport {
        require(requests.isNotEmpty())
        currentCoroutineContext().ensureActive()
        val batch = requests.toList()
        val first = batch.first()
        val source = first.history.segment.partition
        val zone = first.history.segment.zone
        val month = YearMonth.from(first.anchor)
        val start = month.atDay(1).atStartOfDay(zone).toInstant()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
        require(source.isNotBlank() && cutoff >= end) { "Only replay a closed month" }
        val keys = hashMapOf<K, Int>()
        val seen = hashSetOf<TimingHistory<String>>()
        for (r in batch) {
            require(keys.put(r.key, keys.size) == null && partition(r.key) == source)
            require(r.history.segment.partition == source && r.history.segment.zone == zone)
            require(YearMonth.from(r.anchor) == month)
            if (seen.add(r.history))
                require(
                    r.history.rows.any {
                        it.finalizedAt <= start &&
                            YearMonth.from(it.anchor) >=
                                month.minusMonths(policy.historyMonths.toLong()) &&
                            YearMonth.from(it.anchor) < month
                    }
                ) {
                    "Missing pre-cycle history"
                }
        }
        val planner = PrefetchPlanner<K, String, String>(partition, { it })
        fun jobs(profile: PrefetchProfile) =
            planner
                .plan(batch, mapOf(source to policy.forProfile(profile)), start)
                .mapNotNull { it.job }
                .sortedBy { it.due }
        val economy = jobs(PrefetchProfile.ECONOMY)
        val coverage = jobs(PrefetchProfile.COVERAGE)

        val opened = hashSetOf<K>()
        for (event in trace) {
            currentCoroutineContext().ensureActive()
            require(event.key in keys && event.at >= start && event.at < end)
            when (event.kind) {
                ReplayKind.OPEN -> require(opened.add(event.key)) { "Duplicate first opening" }
                ReplayKind.READ -> require(event.key in opened) { "Read without a first opening" }
                ReplayKind.CHANGE -> Unit
            }
        }
        val a = run(trace, economy, start, policy, push)
        val b = run(trace, coverage, start, policy, push)
        val trial =
            if (opened.isEmpty()) null
            else TrialPair(source, end, opened.size, a.openings, b.openings)
        return ReplayReport(trial, a, b)
    }

    private suspend fun run(
        trace: Sequence<ReplayEvent<K>>,
        jobs: List<Preparation<K>>,
        start: Instant,
        policy: TimingPolicy,
        push: Boolean,
    ): ReplayCounts {
        val time = ReplayClock(start)
        val versions = mutableMapOf<K, Int>()
        var calls = 0
        var reads = 0
        var stale = 0
        var freshOpen = 0
        var staleOpen = 0
        var misses = 0
        var hit: Boolean? = null
        val observation =
            CacheObservation(ThreadLocal<Boolean>().asContextElement(true)) { hit = it }
        val cache =
            CacheOnCue.create<K, Int> {
                clock = time
                dispatcher = Dispatchers.Unconfined
                storage = MemoryStorage(capacity, hotCapacity)
                maxAge = policy.maxAge
                refreshAfter = policy.refreshAfter
                source(
                    CacheDataSource { key ->
                        calls = Math.incrementExact(calls)
                        versions.getOrDefault(key, 0)
                    }
                )
            }
        cache.use {
            var next = 0
            for (event in trace) {
                currentCoroutineContext().ensureActive()
                // Equal-time changes precede preparations, which precede first and repeat reads.
                while (
                    next < jobs.size &&
                        (jobs[next].due < event.at ||
                            (jobs[next].due == event.at && event.kind != ReplayKind.CHANGE))
                ) {
                    val job = jobs[next++]
                    time.now = job.due
                    check(cache.prepare(job))
                }
                time.now = event.at
                val key = event.key
                if (event.kind == ReplayKind.CHANGE) {
                    versions[key] = Math.incrementExact(versions.getOrDefault(key, 0))
                    if (push) cache.invalidate(key)
                    continue
                }
                hit = null
                val value = withContext(observation) { cache.get(key) }
                val cached = checkNotNull(hit)
                val current = value == versions.getOrDefault(key, 0)
                reads++
                if (!cached) misses++
                if (!current) stale++
                if (event.kind == ReplayKind.OPEN) {
                    if (cached && current) freshOpen++
                    if (!current) staleOpen++
                }
            }
            // Bill all scheduled work, including work for accounts that never opened.
            while (next < jobs.size) {
                currentCoroutineContext().ensureActive()
                val job = jobs[next++]
                time.now = job.due
                check(cache.prepare(job))
            }
        }
        val background = calls - misses - jobs.size
        check(background >= 0)
        return ReplayCounts(
            ProfileOutcome(freshOpen, staleOpen, calls),
            reads,
            stale,
            misses,
            jobs.size,
            background,
        )
    }
}
