package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.Tier
import java.time.*
import java.time.temporal.ChronoUnit

class TimingRequest<K : Any, P : Any>(
    val key: K,
    val anchor: LocalDateTime,
    val history: TimingHistory<P>,
)

enum class TimingReason {
    PLANNED,
    LOW_VALUE,
    NO_WINDOW,
    SOURCE_BUDGET,
    HOUR_LIMIT,
}

class TimingPlan<K : Any>
internal constructor(
    val key: K,
    val predictedVisit: Instant,
    val correction: Duration,
    val drift: Boolean,
    val observations: Int,
    val visits: Int,
    val reason: TimingReason,
    val score: WindowScore?,
    val job: Preparation<K>?,
)

/** One joint admission round for all cohorts sharing a backend. Ties preserve input order. */
class PrefetchPlanner<K : Any, P : Any, S : Any>(
    private val partition: (K) -> P,
    private val source: (P) -> S,
) {
    private data class Candidate(val index: Int, val due: Instant, val score: WindowScore)

    private data class Forecast<S : Any>(val source: S, val predicted: Instant, val fit: TimingFit)

    fun plan(
        requests: List<TimingRequest<K, P>>,
        policies: Map<S, TimingPolicy>,
        cutoff: Instant,
    ): List<TimingPlan<K>> {
        val fits = mutableMapOf<Pair<TimingHistory<P>, YearMonth>, TimingFit>()
        // Cache only within this round. Corrections can differ at a month boundary.
        val adjusted = LinkedHashMap<Triple<TimingHistory<P>, YearMonth, Duration>, TimingFit>()
        val forecasts = mutableListOf<Forecast<S>>()
        val options = mutableListOf<Candidate>()
        val best = arrayOfNulls<Candidate>(requests.size)
        val selected = arrayOfNulls<Candidate>(requests.size)
        val reasons = Array(requests.size) { TimingReason.NO_WINDOW }
        val seen = hashSetOf<K>()
        val histories = mutableMapOf<Segment<P>, TimingHistory<P>>()
        requests.forEachIndexed { index, request ->
            require(seen.add(request.key)) { "Duplicate preparation key" }
            val history = request.history
            val segment = history.segment
            require(segment.partition == partition(request.key))
            require(histories.getOrPut(segment) { history } === history) {
                "Share one history snapshot per cohort"
            }
            val backend = source(segment.partition)
            val policy = policies.getValue(backend)
            val month = YearMonth.from(request.anchor)
            val unconstrained =
                fits.getOrPut(history to month) { TimingModel.fit(history, cutoff, month, policy) }
            val begin = month.atDay(1).atStartOfDay(segment.zone).toInstant()
            val end = month.plusMonths(1).atDay(1).atStartOfDay(segment.zone).toInstant()
            val anchor = request.anchor.atZone(segment.zone).toInstant()
            val predicted = anchor.plus(unconstrained.correction).coerceIn(begin, end.minusNanos(1))
            val applied = Duration.between(anchor, predicted)
            val fit =
                if (applied == unconstrained.correction) unconstrained
                else
                    adjusted.getOrPut(Triple(history, month, applied)) {
                        if (adjusted.size >= 256) adjusted.remove(adjusted.keys.first())
                        TimingModel.fit(history, cutoff, month, policy, applied)
                    }
            forecasts.add(Forecast(backend, predicted, fit))
            for (score in fit.scores) {
                val due = predicted.minus(score.lead)
                if (due < cutoff || due.atZone(segment.zone).hour !in policy.allowedHours) continue
                val option = Candidate(index, due, score)
                val previous = best[index]
                if (
                    previous == null ||
                        score.value > previous.score.value ||
                        (score.value == previous.score.value && due > previous.due)
                )
                    best[index] = option
                if (score.value > policy.minimumValue) options.add(option)
            }
            if (best[index] != null) reasons[index] = TimingReason.LOW_VALUE
        }

        val used = mutableMapOf<S, Int>()
        val hourly = mutableMapOf<Pair<S, Instant>, Int>()
        options.sortWith(
            compareByDescending<Candidate> { it.score.value }
                .thenBy { it.index }
                .thenByDescending { it.due }
        )
        for (option in options) {
            val i = option.index
            if (selected[i] != null) continue
            val backend = forecasts[i].source
            val policy = policies.getValue(backend)
            val hour = backend to option.due.truncatedTo(ChronoUnit.HOURS)
            when {
                used.getOrDefault(backend, 0) >= policy.budget ->
                    reasons[i] = TimingReason.SOURCE_BUDGET
                hourly.getOrDefault(hour, 0) >= policy.hourlyBudget ->
                    reasons[i] = TimingReason.HOUR_LIMIT
                else -> {
                    used[backend] = used.getOrDefault(backend, 0) + 1
                    hourly[hour] = hourly.getOrDefault(hour, 0) + 1
                    selected[i] = option
                    reasons[i] = TimingReason.PLANNED
                }
            }
        }

        return requests.mapIndexed { i, request ->
            val forecast = forecasts[i]
            val fit = forecast.fit
            val job =
                selected[i]?.let {
                    val deadline =
                        minOf(
                            it.due.plus(policies.getValue(forecast.source).window),
                            it.due.truncatedTo(ChronoUnit.HOURS).plusSeconds(3600),
                        )
                    Preparation(request.key, Tier.HOT, it.due, deadline)
                }
            TimingPlan(
                request.key,
                forecast.predicted,
                Duration.between(
                    request.anchor.atZone(request.history.segment.zone).toInstant(),
                    forecast.predicted,
                ),
                fit.drift,
                fit.observations,
                fit.visits,
                reasons[i],
                (selected[i] ?: best[i])?.score,
                job,
            )
        }
    }
}
