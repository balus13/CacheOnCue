package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** Choose the center of a symmetric tolerance window for a single calendar month. */
object MonthlyWindow {
    /**
     * Preserve the point forecast separately. Only use this center when every in-month outcome
     * within radiusDays has the same value. Never shift an expired date or a skipped prediction.
     */
    @JvmStatic
    fun center(prediction: Prediction, cutoff: Instant, radiusDays: Int): LocalDate? {
        require(radiusDays in 0..31)
        if (prediction !is Prediction.Expected) return null
        val date = prediction.date
        val today = cutoff.atZone(prediction.zone).toLocalDate()
        if (date < today) return null
        val month = YearMonth.from(date)
        val first = maxOf(month.atDay(1), today)
        val last = month.atEndOfMonth()
        val left = first.dayOfMonth + radiusDays
        val right = last.dayOfMonth - radiusDays
        // If the remaining interval is short, every center in [right, left] covers it.
        return month.atDay(date.dayOfMonth.coerceIn(minOf(left, right), maxOf(left, right)))
    }
}
