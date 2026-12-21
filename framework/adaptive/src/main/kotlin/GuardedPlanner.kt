package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Preparation
import java.sql.SQLException
import java.time.*

enum class PrefetchProfile {
    DEMAND,
    ECONOMY,
    COVERAGE,
}

enum class GuardReason {
    SELECTED,
    OFFLINE,
    MISSING_HISTORY,
    HISTORY_FAILURE,
    INSUFFICIENT,
    QUALITY,
    RETAINED,
}

/** Counts over exactly the same set of first reads in both policy replays. */
data class ProfileOutcome(val fresh: Int, val stale: Int, val calls: Int) {
    init {
        require(fresh >= 0 && stale >= 0 && calls >= 0)
    }
}

data class TrialPair(
    val source: String,
    val closedAt: Instant,
    val visits: Int,
    val economy: ProfileOutcome,
    val coverage: ProfileOutcome,
) {
    init {
        require(source.isNotBlank() && visits > 0)
        for (result in listOf(economy, coverage)) require(
            result.fresh.toLong() + result.stale <= visits
        )
    }
}

data class SourceGuard(
    val policy: TimingPolicy,
    val minVisits: Int = 100,
    val maxAge: Duration = Duration.ofDays(35),
    val freshFloor: Double = 0.50,
    val staleCeiling: Double = 0.01,
    val callsPerVisit: Double = 4.0,
    val callCost: Double = 0.08,
    val switchMargin: Double = 0.02,
) {
    init {
        require(minVisits > 0 && maxAge > Duration.ZERO)
        require(listOf(freshFloor, staleCeiling, switchMargin).all { it in 0.0..1.0 })
        require(listOf(callsPerVisit, callCost).all { it.isFinite() && it >= 0 && it <= 1e6 })
    }

    fun choose(
        cutoff: Instant,
        trial: TrialPair?,
        current: PrefetchProfile = PrefetchProfile.DEMAND,
        online: Boolean = true,
    ): Selection = selectProfile(cutoff, trial, current, online, emptySet())
}

internal fun SourceGuard.selectProfile(
    cutoff: Instant,
    trial: TrialPair?,
    current: PrefetchProfile,
    online: Boolean,
    excluded: Set<PrefetchProfile>,
): Selection {
    if (!online) return Selection(PrefetchProfile.DEMAND, GuardReason.OFFLINE)
    if (
        trial == null ||
            trial.closedAt > cutoff ||
            Duration.between(trial.closedAt, cutoff) > maxAge ||
            trial.visits < minVisits
    )
        return Selection(PrefetchProfile.DEMAND, GuardReason.INSUFFICIENT)
    val n = trial.visits.toDouble()
    val scores =
        mapOf(PrefetchProfile.ECONOMY to trial.economy, PrefetchProfile.COVERAGE to trial.coverage)
            .filterKeys { it !in excluded }
            .filterValues {
                it.fresh / n >= freshFloor &&
                    it.stale / n <= staleCeiling &&
                    it.calls / n <= callsPerVisit
            }
            .mapValues { (_, v) -> (v.fresh - callCost * v.calls) / n }
    val best =
        scores.maxByOrNull { it.value }
            ?: return Selection(PrefetchProfile.DEMAND, GuardReason.QUALITY)
    val prior = scores[current]
    if (prior != null && best.key != current && best.value - prior <= switchMargin)
        return Selection(current, GuardReason.RETAINED)
    return Selection(best.key, GuardReason.SELECTED)
}

data class Selection(val profile: PrefetchProfile, val reason: GuardReason)

data class GuardedRequest<K : Any>(
    val key: K,
    val anchor: LocalDateTime,
    val segment: Segment<String>,
)

class GuardedBatch<K : Any>
internal constructor(val selection: Selection, val plans: List<TimingPlan<K>>) {
    val jobs: List<Preparation<K>> = plans.mapNotNull { it.job }
}

fun interface HistoryReader {
    /** Return null for unavailable evidence. SQL errors are isolated by GuardedPlanner. */
    fun load(
        segment: Segment<String>,
        month: YearMonth,
        months: Int,
        cutoff: Instant,
    ): TimingHistory<String>?
}

/** Blocking. Submit one bounded batch per source on a host-owned IO executor. */
class GuardedPlanner<K : Any>(
    private val reader: HistoryReader,
    private val partition: (K) -> String,
) {
    fun plan(
        requests: List<GuardedRequest<K>>,
        guard: SourceGuard,
        cutoff: Instant,
        trial: TrialPair?,
        current: PrefetchProfile = PrefetchProfile.DEMAND,
        online: Boolean = true,
    ): GuardedBatch<K> =
        build(requests, guard, cutoff, trial, guard.choose(cutoff, trial, current, online))

    /** Apply the paired traffic ceiling and quality gates in a single selection. */
    fun planWithinTraffic(
        requests: List<GuardedRequest<K>>,
        guard: SourceGuard,
        cutoff: Instant,
        trial: TrialPair?,
        demandCalls: Int?,
        extraBasisPoints: Int = 0,
        current: PrefetchProfile = PrefetchProfile.DEMAND,
        online: Boolean = true,
    ): GuardedBatch<K> =
        build(
            requests,
            guard,
            cutoff,
            trial,
            guard.chooseWithinTraffic(cutoff, trial, demandCalls, extraBasisPoints, current, online),
        )

    private fun build(
        requests: List<GuardedRequest<K>>,
        guard: SourceGuard,
        cutoff: Instant,
        trial: TrialPair?,
        selected: Selection,
    ): GuardedBatch<K> {
        require(requests.isNotEmpty())
        val target = YearMonth.from(requests.first().anchor)
        val source = requests.first().segment.partition
        require(trial == null || trial.source == source)
        val keys = hashSetOf<K>()
        for (r in requests) {
            require(r.segment.partition == source && partition(r.key) == source)
            require(keys.add(r.key) && YearMonth.from(r.anchor) == target)
        }
        if (selected.profile == PrefetchProfile.DEMAND) return GuardedBatch(selected, emptyList())
        val policy = guard.policy.forProfile(selected.profile)
        val histories = mutableMapOf<Segment<String>, TimingHistory<String>>()
        for (segment in requests.map { it.segment }.distinct()) {
            val history =
                try {
                    reader.load(segment, target, policy.historyMonths, cutoff)
                } catch (_: SQLException) {
                    return GuardedBatch(
                        Selection(PrefetchProfile.DEMAND, GuardReason.HISTORY_FAILURE),
                        emptyList(),
                    )
                }
            if (
                history == null ||
                    history.rows.none {
                        it.finalizedAt <= cutoff &&
                            YearMonth.from(it.anchor) >=
                                target.minusMonths(policy.historyMonths.toLong()) &&
                            YearMonth.from(it.anchor) < target
                    }
            )
                return GuardedBatch(
                    Selection(PrefetchProfile.DEMAND, GuardReason.MISSING_HISTORY),
                    emptyList(),
                )
            require(history.segment == segment)
            histories[segment] = history
        }
        val plans =
            PrefetchPlanner<K, String, String>(partition, { it })
                .plan(
                    requests.map {
                        TimingRequest(it.key, it.anchor, histories.getValue(it.segment))
                    },
                    mapOf(source to policy),
                    cutoff,
                )
        return GuardedBatch(selected, plans)
    }
}
