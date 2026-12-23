package io.github.balus13.cacheoncue.prediction

import java.time.*
import kotlin.math.abs

/** One returned key-month. issued is the actual point prediction logged before the outcome. */
data class MonthlyReturn(
    val center: LocalDate,
    val actual: LocalDate,
    val knownAt: Instant,
    val issued: LocalDate? = null,
) {
    init {
        require(YearMonth.from(center) == YearMonth.from(actual))
        require(issued == null || YearMonth.from(issued) == YearMonth.from(actual))
    }
}

enum class MonthlyRule {
    CALIBRATED,
    CENTER,
    MIDPOINT,
    MEDIAN,
}

/** A null range indicates fewer than thirty recorded errors in the trailing three months. */
data class MonthlyEstimate(
    val date: LocalDate,
    val range: ClosedRange<LocalDate>?,
    val rule: MonthlyRule,
)

/** Immutable model for one cohort, one calendar and one target month. */
class MonthlySelection
private constructor(
    val month: YearMonth,
    val zone: ZoneId,
    val rule: MonthlyRule,
    val sampleSize: Int,
    val errorCount: Int,
    private val anchor: Int?,
    private val median: Int,
    private val radius: Int?,
    private val weekdays: IntArray,
) {
    companion object {
        private const val MIN_SAMPLE = 30

        private fun quantile(counts: IntArray, rank: Int): Int {
            var left = rank
            return counts.indices.first {
                left -= counts[it]
                left <= 0
            }
        }

        private fun point(rule: MonthlyRule, center: Int, anchor: Int?, median: Int): Int =
            when (rule) {
                MonthlyRule.CALIBRATED ->
                    center - (center - (anchor ?: center) + 1).coerceAtLeast(0) / 3
                MonthlyRule.CENTER -> center
                MonthlyRule.MIDPOINT -> (center + median + 1) / 2
                MonthlyRule.MEDIAN -> median
            }

        /** Fit at the first local midnight. Supply one finalized row per eligible return. */
        @JvmStatic
        fun fit(
            month: YearMonth,
            zone: ZoneId,
            baseline: MonthlyCalibration,
            returns: Iterable<MonthlyReturn>,
        ): MonthlySelection {
            require(baseline.availableFrom <= month)
            val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
            val first = month.minusMonths(3).atDay(1)
            val weekdays = IntArray(8)
            val days = IntArray(32)
            val errors = IntArray(31)
            val pairs = Array(32) { IntArray(32) }
            var n = 0
            var logged = 0
            for (row in returns) {
                if (row.knownAt > cutoff || row.actual < first || row.actual >= month.atDay(1))
                    continue
                require(row.knownAt.atZone(zone).toLocalDate() >= row.actual)
                require(n < Int.MAX_VALUE)
                days[row.actual.dayOfMonth]++
                weekdays[row.actual.dayOfWeek.value]++
                pairs[row.center.dayOfMonth][row.actual.dayOfMonth]++
                n++
                row.issued?.let {
                    errors[abs(it.dayOfMonth - row.actual.dayOfMonth)]++
                    logged++
                }
            }
            val median = if (n == 0) 1 else quantile(days, n / 2 + n % 2)
            val anchor = baseline.medianDay
            val fallback = if (anchor == null) MonthlyRule.CENTER else MonthlyRule.CALIBRATED
            // No challenger may lose three-day hits on the same trailing sample.
            fun loss(candidate: MonthlyRule): Pair<Long, Long> {
                var absolute = 0L
                var missed = 0L
                for (center in 1..31) {
                    val estimate = point(candidate, center, anchor, median)
                    for (actual in 1..31) {
                        val count = pairs[center][actual].toLong()
                        val error = abs(estimate - actual)
                        absolute += count * error
                        if (error > 3) missed += count
                    }
                }
                return absolute to missed
            }
            var selected = fallback
            if (n >= MIN_SAMPLE) {
                val (baseError, baseMisses) = loss(fallback)
                var best = (baseError + 3 * baseMisses) * 10
                for (candidate in MonthlyRule.entries) {
                    val (error, misses) = loss(candidate)
                    val score = (error + 3 * misses) * 10 + n
                    if (misses <= baseMisses && error <= baseError && score < best) {
                        selected = candidate
                        best = score
                    }
                }
            }
            val radius =
                if (logged < MIN_SAMPLE) null
                else quantile(errors, ((logged + 1L) * 4 + 4).div(5).toInt())
            return MonthlySelection(
                month,
                zone,
                selected,
                n,
                logged,
                anchor,
                median,
                radius,
                weekdays,
            )
        }
    }

    // Treat an unobserved weekday as weak evidence only. Never cross month or cutoff.
    private fun adjust(day: Int, first: Int): Int {
        fun count(d: Int) = weekdays[month.atDay(d).dayOfWeek.value]
        if (sampleSize < 100 || count(day) > 0) return day
        return listOf(day - 1, day + 1)
            .filter { it in first..month.lengthOfMonth() && count(it) > 0 }
            .maxByOrNull { count(it) } ?: day
    }

    /** Use the issue-time zone and target month. Never revive an expired or skipped forecast. */
    fun estimate(prediction: Prediction, cutoff: Instant): MonthlyEstimate? {
        if (prediction !is Prediction.Expected) return null
        require(prediction.zone == zone && YearMonth.from(prediction.date) == month)
        val today = cutoff.atZone(zone).toLocalDate()
        require(today >= month.atDay(1))
        val center = MonthlyWindow.center(prediction, cutoff, 3) ?: return null
        val initial =
            point(rule, center.dayOfMonth, anchor, median)
                .coerceIn(today.dayOfMonth, month.lengthOfMonth())
        val day = adjust(initial, today.dayOfMonth)
        val range =
            radius?.let {
                month.atDay(maxOf(today.dayOfMonth, day - it))..month.atDay(
                        minOf(month.lengthOfMonth(), day + it)
                    )
            }
        return MonthlyEstimate(month.atDay(day), range, rule)
    }
}
