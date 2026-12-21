package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Preparation
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Compare both profiles with demand-only calls from the same closed trace. */
fun SourceGuard.chooseWithinTraffic(
    cutoff: Instant,
    trial: TrialPair?,
    demandCalls: Int?,
    extraBasisPoints: Int = 0,
    current: PrefetchProfile = PrefetchProfile.DEMAND,
    online: Boolean = true,
): Selection {
    require(extraBasisPoints in 0..10000)
    require(demandCalls == null || demandCalls >= 0)
    if (demandCalls == null || trial == null) return choose(cutoff, null, current, online)
    val ceiling = demandCalls.toLong() * (10000 + extraBasisPoints) / 10000
    val excluded = buildSet {
        if (trial.economy.calls > ceiling) add(PrefetchProfile.ECONOMY)
        if (trial.coverage.calls > ceiling) add(PrefetchProfile.COVERAGE)
    }
    return selectProfile(cutoff, trial, current, online, excluded)
}

enum class Admission {
    ACCEPTED,
    DISABLED,
    OUTSIDE_WINDOW,
    DUPLICATE,
    HOUR_LIMIT,
    CYCLE_LIMIT,
}

/**
 * One shared instance per source and cycle in one JVM. Claim immediately before dispatch. Charges
 * survive failures. Demand traffic never passes through this gate.
 */
class DispatchBudget<K : Any>(
    val source: String,
    private val start: Instant,
    private val end: Instant,
    private val limit: Int,
    private val hourlyLimit: Int,
    private val partition: (K) -> String,
) {
    private val accepted = HashSet<K>()
    private val hours = mutableMapOf<Instant, Int>()

    init {
        require(source.isNotBlank() && start < end)
        require(limit >= 0 && hourlyLimit >= 0)
    }

    fun claim(job: Preparation<K>, now: Instant, profile: PrefetchProfile): Admission {
        require(partition(job.key) == source)
        if (profile == PrefetchProfile.DEMAND) return Admission.DISABLED
        if (now < start || now >= end || now < job.due || now >= job.deadline)
            return Admission.OUTSIDE_WINDOW
        val hour = now.truncatedTo(ChronoUnit.HOURS)
        synchronized(this) {
            if (job.key in accepted) return Admission.DUPLICATE
            if (accepted.size >= limit) return Admission.CYCLE_LIMIT
            val count = hours[hour] ?: 0
            if (count >= hourlyLimit) return Admission.HOUR_LIMIT
            accepted.add(job.key)
            hours[hour] = count + 1
            return Admission.ACCEPTED
        }
    }

    @Synchronized fun used(): Int = accepted.size

    @Synchronized fun peakHour(): Int = hours.values.maxOrNull() ?: 0
}
