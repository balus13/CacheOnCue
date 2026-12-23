package io.github.balus13.cacheoncue.prediction

import java.time.*
import kotlin.math.abs

/**
 * Experimental timing for the default three-day radius. Fit once per source and local calendar.
 * Include every issued prediction, even unselected keys and finalized non-returns.
 */
class AdaptiveWindows(
    private val month: YearMonth,
    zone: ZoneId,
    outcomes: Iterable<PrefetchOutcome>,
) {
    private val verifyScoring = AdaptiveWindows::class.java.desiredAssertionStatus()
    private val last = month.lengthOfMonth()
    private val pooled = Array(32) { LongArray(32) }

    private val recent = Array(32) { LongArray(32) }

    private val sparse = Array(32) { LongArray(32) }

    init {
        val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
        val previous = month.minusMonths(1)
        val history = month.minusMonths(3)..previous
        for (row in outcomes) {
            val period = YearMonth.from(row.forecast)
            if (period !in history || row.knownAt > cutoff) continue
            require(row.knownAt >= period.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
            val actual = row.firstEvent?.dayOfMonth ?: 0
            val day = row.forecast.dayOfMonth
            for (target in maxOf(1, day - 3)..minOf(last, day + 3)) {
                pooled[target][actual]++
                if ((row.activeMonths ?: 0) in 1..5) sparse[target][actual]++
                if (period == previous) recent[target][actual]++
            }
        }
    }

    private fun validate(original: LocalDate, baseline: LocalDate): Int {
        require(YearMonth.from(original) == month && YearMonth.from(baseline) == month)
        val day = original.dayOfMonth
        require(abs(day - baseline.dayOfMonth) <= 3)
        if (day !in 4..last - 3) require(original == baseline)
        else require(baseline.dayOfMonth in 4..last - 3)
        return day
    }

    private fun hits(counts: LongArray, center: Int) = (center - 3..center + 3).sumOf { counts[it] }

    private fun choose(day: Int, baseline: LocalDate, counts: LongArray): LocalDate {
        if (day !in 4..last - 3) return baseline
        val support = (1..last).sumOf { counts[it] }
        if (support < 20) return baseline
        val current = hits(counts, baseline.dayOfMonth)
        var best = maxOf(4, day - 3)
        var total = hits(counts, best)
        var peak = total
        for (center in best + 1..minOf(last - 3, day + 3)) {
            total += counts[center + 3] - counts[center - 4]
            if (total > peak || (total == peak && abs(center - day) < abs(best - day))) {
                best = center
                peak = total
            }
        }
        // Cross-check every range against the previous scorer in assertion-enabled builds.
        if (verifyScoring) {
            val reference =
                (maxOf(4, day - 3)..minOf(last - 3, day + 3)).maxWith(
                    compareBy<Int> { hits(counts, it) }.thenBy { -abs(it - day) }
                )
            check(best == reference && peak == hits(counts, reference))
        }
        val gain = peak - current
        return if (gain >= 2 && gain * 20 >= support) month.atDay(best) else baseline
    }

    /** Supply the original forecast and its RC22 suggestedCenter. */
    fun pooledCenter(original: LocalDate, baseline: LocalDate): LocalDate =
        choose(validate(original, baseline), baseline, pooled[original.dayOfMonth])

    /** Prefer recent evidence only after a material drop in coverage of the incumbent window. */
    fun driftCenter(original: LocalDate, baseline: LocalDate): LocalDate {
        val incumbent = pooledCenter(original, baseline)
        val day = original.dayOfMonth
        if (day !in 4..last - 3) return incumbent
        val fresh = recent[day]
        val all = pooled[day]
        val n = (1..last).sumOf { fresh[it] }
        val prior = (1..last).sumOf { all[it] } - n
        if (minOf(n, prior) < 20) return incumbent
        val now = hits(fresh, incumbent.dayOfMonth)
        val before = hits(all, incumbent.dayOfMonth) - now
        val drop = before.toDouble() / prior - now.toDouble() / n
        return if (drop >= 0.20) choose(day, incumbent, fresh) else incumbent
    }

    /** Use a separate pool for keys active in at most five of the last twelve months. */
    fun activityCenter(original: LocalDate, baseline: LocalDate, activeMonths: Int): LocalDate {
        require(activeMonths in 1..12)
        val incumbent = driftCenter(original, baseline)
        return if (activeMonths <= 5)
            choose(original.dayOfMonth, incumbent, sparse[original.dayOfMonth])
        else incumbent
    }

    /** Provisional advice for two consistent recent observations. This never authorizes a load. */
    fun provisionalCenter(days: List<Int>): LocalDate? {
        require(days.size == 2)
        days.forEachIndexed { i, d -> require(d in 0..month.minusMonths(2L - i).lengthOfMonth()) }
        if (0 in days || abs(days[0] - days[1]) > 3) return null
        val anchor = month.atDay(minOf(last, (days.sum() + 1) / 2))
        val counts = sparse[anchor.dayOfMonth]
        if ((1..last).sumOf { counts[it] } < 20) return null
        return choose(anchor.dayOfMonth, anchor, counts)
    }

    /** A veto only: do not apply to rejected candidates or backfill the released budget. */
    fun retainLoad(
        original: LocalDate,
        center: LocalDate,
        activeMonths: Int,
        hitBenefit: Double,
        wastedLoadCost: Double,
    ): Boolean {
        val day = validate(original, center)
        require(activeMonths in 1..12)
        require(hitBenefit > 0 && wastedLoadCost > 0 && (hitBenefit + wastedLoadCost).isFinite())
        val counts = if (activeMonths <= 5) sparse[day] else pooled[day]
        val n = counts.sum()
        if (n < 40) return true
        val useful =
            (maxOf(1, center.dayOfMonth - 3)..minOf(last, center.dayOfMonth + 3)).sumOf {
                counts[it]
            }
        val rate = useful.toDouble() / n
        // Only veto when even the one-sided Wilson upper bound is below break-even.
        val z = 1.645
        val square = z * z
        val upper =
            (rate +
                square / (2 * n) +
                z * kotlin.math.sqrt((rate * (1 - rate) + square / (4 * n)) / n)) / (1 + square / n)
        return upper >= wastedLoadCost / (hitBenefit + wastedLoadCost)
    }
}
