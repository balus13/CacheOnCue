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
    private val last = month.lengthOfMonth()
    private val pooled = Array(32) { LongArray(32) }

    private val recent = Array(32) { LongArray(32) }

    init {
        val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
        for (row in outcomes) {
            val period = YearMonth.from(row.forecast)
            if (period !in month.minusMonths(3)..month.minusMonths(1) || row.knownAt > cutoff)
                continue
            require(row.knownAt >= period.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
            val actual = row.firstEvent?.dayOfMonth ?: 0
            val day = row.forecast.dayOfMonth
            for (target in maxOf(1, day - 3)..minOf(last, day + 3)) {
                pooled[target][actual]++
                if (period == month.minusMonths(1)) recent[target][actual]++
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
        val best =
            (maxOf(4, day - 3)..minOf(last - 3, day + 3)).maxWith(
                compareBy<Int> { hits(counts, it) }.thenBy { -abs(it - day) }
            )
        val gain = hits(counts, best) - current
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
}
