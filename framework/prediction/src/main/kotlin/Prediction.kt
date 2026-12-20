package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

enum class Signal {
    CYCLE,
    VISIT,
}

/**
 * Revisions share the same id within one key and signal. A retraction supersedes an earlier
 * observation.
 */
data class Observation<K : Any>(
    val key: K,
    val id: String,
    val occurredAt: Instant,
    val knownAt: Instant,
    val signal: Signal = Signal.CYCLE,
    val retracted: Boolean = false,
    val automatic: Boolean = false,
) {
    init {
        require(id.isNotBlank())
    }

    override fun toString() = "Observation(signal=$signal)"
}

enum class Exclusion {
    OVERDUE,
    AUTOMATIC,
    INCOMPLETE,
    IRREGULAR,
    CONFLICT,
    PAST,
}

sealed interface Prediction {
    data class Skipped(val reason: Exclusion) : Prediction

    data class Expected(
        val date: LocalDate,
        val zone: ZoneId,
        val band: VisitBand?,
        val spreadDays: Int,
        val monthsUsed: Int,
    ) : Prediction
}

/** A local wall-clock interval, independent of UTC offset. */
data class VisitBand(val startHour: Int, val endHourExclusive: Int) {
    init {
        require(startHour in 0..23 && endHourExclusive in (startHour + 1)..24)
    }
}

fun interface DayEstimator {
    /** Days in ascending month order, oldest first. */
    fun estimate(days: List<Int>): Int
}

enum class Estimate : DayEstimator {
    MEAN,
    MEDIAN,
    RECENCY;

    override fun estimate(days: List<Int>): Int {
        require(days.size in 1..12 && days.all { it in 1..31 })
        return when (this) {
            MEAN -> rounded(days.sum(), days.size)
            MEDIAN -> {
                val sorted = days.sorted()
                (sorted[(days.size - 1) / 2] + sorted[days.size / 2] + 1) / 2
            }
            RECENCY ->
                rounded(days.indices.sumOf { (it + 1) * days[it] }, days.size * (days.size + 1) / 2)
        }
    }

    private fun rounded(n: Int, d: Int) = (n + d / 2) / d
}

data class ForecastWindow(val cutoff: Instant, val target: YearMonth, val zone: ZoneId) {
    val current: YearMonth = YearMonth.from(cutoff.atZone(zone))

    init {
        require(target >= current)
    }
}
