package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** Immutable first-event estimate for one cohort. Retains no individual dates. */
class MonthlyCalibration private constructor(val availableFrom: YearMonth, val medianDay: Int?) {
    companion object {
        /**
         * Supply one known first event per returned, forecasted key-month in the same local
         * calendar. Reject incomplete or future months. Use only the three preceding closed months.
         */
        @JvmStatic
        fun fit(availableFrom: YearMonth, returns: Iterable<LocalDate>): MonthlyCalibration {
            val first = availableFrom.minusMonths(3).atDay(1)
            val end = availableFrom.atDay(1)
            val counts = LongArray(32)
            var size = 0L
            for (date in returns) {
                require(date < end) { "Calibration requires closed months" }
                if (date >= first) {
                    counts[date.dayOfMonth]++
                    size++
                }
            }
            // The lower median is an observed day even for an even sample size.
            var rank = (size + 1) / 2
            val median =
                if (size < 100) null
                else
                    (1..31).first { day ->
                        rank -= counts[day]
                        rank <= 0
                    }
            return MonthlyCalibration(availableFrom, median)
        }
    }

    /** A separate point estimate. Keep the original window for three-day scheduling. */
    fun estimate(prediction: Prediction, cutoff: Instant): LocalDate? {
        if (prediction !is Prediction.Expected) return null
        val center = MonthlyWindow.center(prediction, cutoff, 3) ?: return null
        val today = cutoff.atZone(prediction.zone).toLocalDate()
        val median = medianDay ?: return center
        if (YearMonth.from(today) < availableFrom) return center
        val shift = (center.dayOfMonth - median + 1).coerceAtLeast(0) / 3
        return maxOf(today, center.minusDays(shift.toLong()))
    }
}
