package io.github.balus13.cacheoncue.prediction

import java.time.*
import kotlin.math.abs

/** A snapshot at issue time. Supply contiguous closed months, oldest first. Zero means no event. */
class PersonalHistory(val target: YearMonth, days: List<Int>) {
    val shifted: Boolean
    val seasonal: Boolean
    val depth: Int
    internal val group: Int
    internal val timing: Int
    internal val eligible: Boolean

    init {
        require(days.size in 1..24)
        val recent = days.reversed()
        recent.forEachIndexed { i, d ->
            require(d in 0..target.minusMonths(i + 1L).lengthOfMonth())
        }
        val last = recent.take(3)
        require(last.any { it > 0 })
        val pattern = last.fold(0) { mask, d -> mask * 2 + if (d > 0) 1 else 0 } shl (3 - last.size)
        val older = recent.drop(3).take(9).filter { it > 0 }
        val active = last.filter { it > 0 }
        shifted = older.size >= 3 && active.size == 3 && abs(median(older) - median(active)) >= 7
        seasonal =
            !shifted &&
                recent.size == 24 &&
                recent[11] > 0 &&
                recent[23] > 0 &&
                abs(recent[11] - recent[23]) <= 3
        depth =
            when {
                shifted -> 3
                seasonal -> 24
                else -> minOf(12, recent.size)
            }
        val weighted = mutableListOf<Int>()
        for ((index, day) in recent.take(minOf(depth, 12)).withIndex()) {
            if (day > 0) repeat(if (index < 3) 3 else if (index < 6) 2 else 1) { weighted.add(day) }
        }
        if (seasonal) {
            weighted.add(recent[11])
            weighted.add(recent[23])
        }
        timing = if (median(weighted) <= 4) 0 else 1
        eligible = active.size == 3 && active.max() - active.min() <= 7
        val persistence =
            when {
                recent.size <= 3 -> 0
                older.size * 2 < minOf(9, recent.size - 3) -> 1
                else -> 2
            }
        group = pattern * 3 + persistence
    }

    private fun median(days: List<Int>) = days.sorted()[(days.size - 1) / 2]
}

/** Include finalized non-returns (actual = null) to avoid selection bias. */
data class PersonalOutcome(
    val history: PersonalHistory,
    val actual: LocalDate?,
    val knownAt: Instant,
) {
    init {
        require(actual == null || YearMonth.from(actual) == history.target)
    }
}

data class PersonalEstimate(
    val date: LocalDate?,
    val probability: Double?,
    val pooledProbability: Double?,
)

/** Fit once per local month and cohort. Only fixed-size aggregates survive fitting. */
class PersonalForecast
private constructor(
    private val target: YearMonth,
    private val rates: DoubleArray,
    val pooledProbability: Double?,
    dates: Array<IntArray>,
) {
    private val adjusted =
        Array(2) { bucket ->
            Array(target.lengthOfMonth()) { index ->
                adjust(target.atDay(index + 1), dates[bucket])
            }
        }

    companion object {
        @JvmStatic
        fun fit(
            target: YearMonth,
            zone: ZoneId,
            outcomes: Iterable<PersonalOutcome>,
        ): PersonalForecast {
            val cutoff = target.atDay(1).atStartOfDay(zone).toInstant()
            val counts = LongArray(24)
            val hits = LongArray(24)
            val dates = Array(2) { IntArray(32) }
            for (outcome in outcomes) {
                val h = outcome.history
                if (
                    h.target >= target ||
                        h.target < target.minusMonths(3) ||
                        outcome.knownAt > cutoff
                )
                    continue
                require(
                    outcome.knownAt >=
                        h.target.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
                )
                val weight =
                    when (h.target) {
                        target.minusMonths(1) -> 3L
                        target.minusMonths(2) -> 2L
                        else -> 1L
                    }
                counts[h.group] += weight
                if (outcome.actual != null) {
                    hits[h.group] += weight
                    if (h.eligible) {
                        val bin = dates[h.timing]
                        val day = outcome.actual.dayOfMonth
                        bin[day] = Math.incrementExact(bin[day])
                    }
                }
            }
            val total = counts.sum()
            val pooled = if (total == 0L) null else hits.sum().toDouble() / total
            val rates = DoubleArray(24)
            if (pooled != null)
                for (i in 0..7) {
                    val indices = i * 3..i * 3 + 2
                    val prior =
                        (indices.sumOf { hits[it] } + 20 * pooled) /
                            (indices.sumOf { counts[it] } + 20)
                    for (j in indices) rates[j] = (hits[j] + 40 * prior) / (counts[j] + 40)
                }
            return PersonalForecast(target, rates, pooled, dates)
        }
    }

    /** At month start, pass the 2.10 point estimate or null for abstention. */
    fun estimate(history: PersonalHistory, baseline: MonthlyEstimate?): PersonalEstimate {
        require(history.target == target)
        val day = baseline?.date
        require(day == null || YearMonth.from(day) == target)
        val result =
            if (day == null || !history.eligible) day
            else adjusted[history.timing][day.dayOfMonth - 1]
        return PersonalEstimate(
            result,
            pooledProbability?.let { rates[history.group] },
            pooledProbability,
        )
    }

    private fun adjust(date: LocalDate, bin: IntArray): LocalDate {
        if (bin.sumOf { it.toLong() } < 100L) return date
        val b = date.dayOfMonth
        fun misses(d: Int) = (1..31).sumOf { if (abs(it - d) > 3) bin[it].toLong() else 0L }
        fun error(d: Int) = (1..31).sumOf { abs(it - d) * bin[it].toLong() }
        val limit = misses(b)
        var best = b
        for (d in maxOf(1, b - 2)..minOf(target.lengthOfMonth(), b + 2)) {
            if (bin[d] >= bin[b] && misses(d) <= limit && error(d) < error(best)) best = d
        }
        return target.atDay(best)
    }
}
