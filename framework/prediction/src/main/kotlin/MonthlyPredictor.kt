package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.YearMonth

/** Consumes one key's bounded history. Retains no account data between calls. */
class MonthlyPredictor(
    private val estimator: DayEstimator = Estimate.MEAN,
    private val months: Int = 3,
    private val maxSpread: Int = 7,
    private val bandHours: Int = 4,
    private val minVisitMonths: Int = 3,
) {
    init {
        require(months in 1..12 && maxSpread in 0..30)
        require(bandHours in 1..24 && 24 % bandHours == 0 && minVisitMonths in 1..12)
    }

    private class Revision<K : Any>(var latest: Observation<K>, var conflict: Boolean = false)

    fun <K : Any> predict(
        key: K,
        events: Iterable<Observation<K>>,
        window: ForecastWindow,
        overdue: Boolean = false,
    ): Prediction {
        if (overdue) {
            return Prediction.Skipped(Exclusion.OVERDUE)
        }
        val latest = mutableMapOf<Pair<Signal, String>, Revision<K>>()
        for (event in events) {
            if (
                event.key != key ||
                    event.knownAt > window.cutoff ||
                    event.occurredAt > window.cutoff
            ) {
                continue
            }
            val id = event.signal to event.id
            val prior = latest[id]
            when {
                prior == null || event.knownAt > prior.latest.knownAt ->
                    latest[id] = Revision(event)
                event.knownAt == prior.latest.knownAt && event != prior.latest ->
                    prior.conflict = true
            }
        }
        if (latest.values.any { it.conflict }) {
            return Prediction.Skipped(Exclusion.CONFLICT)
        }
        val cycles = mutableMapOf<YearMonth, Instant>()
        val visits = mutableMapOf<YearMonth, Instant>()
        val start = window.current.minusMonths(12)
        for (revision in latest.values) {
            val event = revision.latest
            if (event.retracted) {
                continue
            }
            val month = YearMonth.from(event.occurredAt.atZone(window.zone))
            if (month < start) {
                continue
            }
            if (event.signal == Signal.CYCLE && event.automatic) {
                return Prediction.Skipped(Exclusion.AUTOMATIC)
            }
            if (month >= window.current) {
                continue
            }
            val map = if (event.signal == Signal.CYCLE) cycles else visits
            val previous = map[month]
            if (previous == null || event.occurredAt < previous) {
                map[month] = event.occurredAt
            }
        }
        val days =
            (months downTo 1).map { offset ->
                cycles[window.current.minusMonths(offset.toLong())]?.atZone(window.zone)?.dayOfMonth
                    ?: return Prediction.Skipped(Exclusion.INCOMPLETE)
            }
        val spread = days.max() - days.min()
        if (spread > maxSpread) {
            return Prediction.Skipped(Exclusion.IRREGULAR)
        }
        val day = estimator.estimate(days)
        require(day in 1..31) { "Day estimator returned an invalid calendar day" }
        val date = window.target.atDay(minOf(day, window.target.lengthOfMonth()))
        if (date < window.cutoff.atZone(window.zone).toLocalDate()) {
            return Prediction.Skipped(Exclusion.PAST)
        }
        return Prediction.Expected(
            date,
            window.zone,
            visitBand(visits.values, window),
            spread,
            months,
        )
    }

    private fun visitBand(visits: Collection<Instant>, window: ForecastWindow): VisitBand? {
        if (visits.size < minVisitMonths) {
            return null
        }
        val counts = IntArray(24 / bandHours)
        for (visit in visits) {
            counts[visit.atZone(window.zone).hour / bandHours]++
        }
        val band = counts.indexOfFirst { it * 2 > visits.size }
        return if (band < 0) null else VisitBand(band * bandHours, (band + 1) * bandHours)
    }
}
