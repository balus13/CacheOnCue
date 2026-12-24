package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** A single fixed shortlist. Only baseline dates are exposed for serving. */
class WindowShadow
@JvmOverloads
constructor(
    val group: String,
    val month: YearMonth,
    val zone: ZoneId,
    inputs: List<PairedWindows.Input>,
    maxActive: Int = Int.MAX_VALUE,
) {
    val baseline: List<PairedWindows.Window> = PeakWindows.original(month, inputs)
    private val plan = PeakWindows.limit(baseline, PairedWindows.plan(month, inputs), maxActive)
    /** One first event per key means only shortened windows can lose a hit. */
    val shortened: Int =
        baseline.indices.count { plan.windows[it].endInclusive < baseline[it].endInclusive }
    val fallback: Boolean
        get() = plan.fallback

    init {
        require(group.isNotBlank())
    }

    class Result
    internal constructor(
        val group: String,
        val month: YearMonth,
        val zone: ZoneId,
        val knownAt: Instant,
        val loads: Int,
        val baselineHits: Int,
        val wins: Int,
        val losses: Int,
    ) {
        val proposedHits: Int
            get() = baselineHits - losses + wins
    }

    /** Supply first event days in original input order. Zero is a finalized non-return. */
    fun score(actualDays: List<Int>, knownAt: Instant): Result {
        require(knownAt >= month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
        require(actualDays.size == baseline.size)
        var hits = 0
        var wins = 0
        var losses = 0
        for ((i, day) in actualDays.withIndex()) {
            require(day in 0..month.lengthOfMonth())
            val start = baseline[i].start.dayOfMonth
            val before = day in start..baseline[i].endInclusive.dayOfMonth
            val after = day in start..plan.windows[i].endInclusive.dayOfMonth
            if (before) hits++
            if (after && !before) wins++
            if (before && !after) losses++
        }
        return Result(group, month, zone, knownAt, baseline.size, hits, wins, losses)
    }
}
