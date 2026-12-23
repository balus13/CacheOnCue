package io.github.balus13.cacheoncue.prediction

import java.time.*
import kotlin.math.abs

/** A finalized forecast, whether selected or not. A null first event means no return. */
data class PrefetchOutcome(
    val forecast: LocalDate,
    val firstEvent: LocalDate?,
    val knownAt: Instant,
    val activeMonths: Int? = null,
) {
    init {
        require(activeMonths == null || activeMonths in 1..12)
        require(firstEvent == null || YearMonth.from(firstEvent) == YearMonth.from(forecast))
    }
}

enum class PrefetchReason {
    NO_DATE,
    NO_PROBABILITY,
    LOW_VALUE,
    BUDGET,
    SELECTED,
}

class PrefetchDecision<K : Any>
internal constructor(
    val key: K,
    val reason: PrefetchReason,
    val usefulProbability: Double?,
    val calibratedReturn: Double?,
    val returnThreshold: Double?,
    val start: LocalDate?,
    val endInclusive: LocalDate?,
)

/** One month, source and local calendar. Admission to this shortlist never authorizes a load. */
class ProbabilityPrefetch
private constructor(
    private val month: YearMonth,
    private val conditional: DoubleArray,
    private val issued: LongArray,
    private val observed: LongArray,
    private val breakEven: Double,
    private val radius: Int,
    private val dayWeights: DoubleArray,
) {
    private val timing = LongArray(32 * 32)

    companion object {
        private fun band(date: LocalDate) = if (date.dayOfMonth <= 7) 0 else 1

        /** Values are incremental relative to a demand-only read. Use the same unit for both. */
        @JvmStatic
        fun fit(
            month: YearMonth,
            zone: ZoneId,
            outcomes: Iterable<PrefetchOutcome>,
            hitBenefit: Double,
            wastedLoadCost: Double,
            radiusDays: Int = 3,
        ): ProbabilityPrefetch =
            train(month, zone, outcomes, hitBenefit, wastedLoadCost, radiusDays, false)

        /**
         * Discount conditional coverage by one smoothed standard error. This is a conservative
         * ranking heuristic. It provides no calibrated confidence bound.
         */
        @JvmStatic
        fun fitCautious(
            month: YearMonth,
            zone: ZoneId,
            outcomes: Iterable<PrefetchOutcome>,
            hitBenefit: Double,
            wastedLoadCost: Double,
            radiusDays: Int = 3,
        ): ProbabilityPrefetch =
            train(month, zone, outcomes, hitBenefit, wastedLoadCost, radiusDays, true)

        private fun train(
            month: YearMonth,
            zone: ZoneId,
            outcomes: Iterable<PrefetchOutcome>,
            hitBenefit: Double,
            wastedLoadCost: Double,
            radiusDays: Int,
            cautious: Boolean,
        ): ProbabilityPrefetch {
            require(radiusDays in 0..30)
            require(
                hitBenefit.isFinite() &&
                    hitBenefit > 0 &&
                    wastedLoadCost.isFinite() &&
                    wastedLoadCost > 0
            )
            require((hitBenefit + wastedLoadCost).isFinite())
            val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
            val first = month.minusMonths(3)
            val issued = LongArray(13)
            val observed = LongArray(13)
            val byActivity = LongArray(26)
            val within = LongArray(26)
            val returns = LongArray(2)
            val hits = LongArray(2)
            val dayReturns = LongArray(32)
            val dayHits = LongArray(32)
            val timing = LongArray(32 * 32)
            for (row in outcomes) {
                val period = YearMonth.from(row.forecast)
                if (period < first || period >= month || row.knownAt > cutoff) continue
                require(row.knownAt >= period.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
                val count = row.activeMonths ?: 0
                issued[count]++
                val actual = row.firstEvent ?: continue
                observed[count]++
                val index = band(row.forecast)
                returns[index]++
                dayReturns[row.forecast.dayOfMonth]++
                timing[row.forecast.dayOfMonth * 32 + actual.dayOfMonth]++
                val group = index * 13 + count
                byActivity[group]++
                if (abs(actual.dayOfMonth - row.forecast.dayOfMonth) <= radiusDays) {
                    hits[index]++
                    dayHits[row.forecast.dayOfMonth]++
                    within[group]++
                }
            }
            val pooled = (hits.sum() + 1.0) / (returns.sum() + 2.0)
            val conditional =
                DoubleArray(26) { group ->
                    val index = group / 13
                    val base = (hits[index] + 20 * pooled) / (returns[index] + 20)
                    val broad = group % 13 == 0
                    val estimate =
                        if (broad) base else (within[group] + 20 * base) / (byActivity[group] + 20)
                    if (!cautious) estimate
                    else {
                        val samples = if (broad) returns[index] else byActivity[group]
                        val error = kotlin.math.sqrt(estimate * (1 - estimate) / (samples + 21.0))
                        (estimate - error).coerceAtLeast(estimate * 0.01)
                    }
                }
            val dayWeights =
                DoubleArray(32) { day ->
                    val base = conditional[if (day <= 7) 0 else 13]
                    (dayHits[day] + 20 * base) / ((dayReturns[day] + 20) * base)
                }
            return ProbabilityPrefetch(
                    month,
                    conditional,
                    issued,
                    observed,
                    wastedLoadCost / (hitBenefit + wastedLoadCost),
                    radiusDays,
                    dayWeights,
                )
                .also { timing.copyInto(it.timing) }
        }
    }

    /**
     * One joint round. Highest useful probability first, ties favor more active keys then input
     * order.
     */
    @JvmOverloads
    fun <K : Any> plan(
        candidates: List<Pair<K, PersonalEstimate>>,
        budget: Int,
        activeMonths: Map<K, Int> = emptyMap(),
    ): List<PrefetchDecision<K>> = rank(candidates, budget, activeMonths, false)

    /**
     * Reorder eligible keys by historical coverage of the forecast day. Scores retain their
     * admission meaning. A ranking weight is never a return probability.
     */
    @JvmOverloads
    fun <K : Any> planByDay(
        candidates: List<Pair<K, PersonalEstimate>>,
        budget: Int,
        activeMonths: Map<K, Int> = emptyMap(),
    ): List<PrefetchDecision<K>> = rank(candidates, budget, activeMonths, true)

    /**
     * Apply a per-key window history to ordering only. Histories are contiguous closed months,
     * oldest first. Zero means no return. All dated candidates must have prior activity.
     */
    fun <K : Any> planByHistory(
        candidates: List<Pair<K, PersonalEstimate>>,
        budget: Int,
        histories: Map<K, List<Int>>,
    ): List<PrefetchDecision<K>> {
        return historyPlan(candidates, budget, histories, false)
    }

    /** Experimental. Reweight a recent reversal only after six observed months. */
    fun <K : Any> planByRecentHistory(
        candidates: List<Pair<K, PersonalEstimate>>,
        budget: Int,
        histories: Map<K, List<Int>>,
    ): List<PrefetchDecision<K>> = historyPlan(candidates, budget, histories, true)

    private fun recentDays(days: List<Int>): List<Int> {
        require(days.size in 1..24)
        days.asReversed().forEachIndexed { i, day ->
            require(day in 0..month.minusMonths(i + 1L).lengthOfMonth())
        }
        return days.takeLast(12)
    }

    /**
     * Suggest a tighter scheduling radius only for six consecutive clustered returns. Fit a
     * separate model at that radius before making any admission decision.
     */
    fun suggestedRadius(date: LocalDate, days: List<Int>): Int {
        require(YearMonth.from(date) == month)
        val last = recentDays(days).takeLast(6)
        if (last.size < 6 || 0 in last) return radius
        return minOf(radius, last.maxOf { abs(it - date.dayOfMonth) } + 1)
    }

    /**
     * Optional timing advice for a previously selected key. Preserve window length and stay within
     * the original radius. This never changes admission or recalibrates probabilities.
     */
    fun suggestedCenter(date: LocalDate): LocalDate {
        require(YearMonth.from(date) == month)
        val day = date.dayOfMonth
        val last = month.lengthOfMonth()
        if (radius == 0 || day - radius < 1 || day + radius > last) return date
        val counts = LongArray(last + 1)
        for (forecast in maxOf(1, day - 1)..minOf(31, day + 1)) {
            for (actual in 1..last) counts[actual] += timing[forecast * 32 + actual]
        }
        val support = counts.sum()
        if (support < 20) return date
        fun hits(center: Int) = (center - radius..center + radius).sumOf { counts[it] }
        val original = hits(day)
        var best = day
        var score = original
        for (distance in 1..radius) {
            for (candidate in listOf(day - distance, day + distance)) {
                if (candidate - radius < 1 || candidate + radius > last) continue
                val observed = hits(candidate)
                if (observed > score) {
                    best = candidate
                    score = observed
                }
            }
        }
        val gain = score - original
        return if (gain >= 2 && gain * 20L >= support) month.atDay(best) else date
    }

    private fun <K : Any> historyPlan(
        candidates: List<Pair<K, PersonalEstimate>>,
        budget: Int,
        histories: Map<K, List<Int>>,
        adaptive: Boolean,
    ): List<PrefetchDecision<K>> {
        val activity = mutableMapOf<K, Int>()
        val coverage = mutableMapOf<K, Pair<Int, Int>>()
        for ((key, estimate) in candidates) {
            val date = estimate.date ?: continue
            val recent = recentDays(histories.getValue(key))
            activity[key] = recent.count { it > 0 }
            if (adaptive && recent.size < 3) continue
            val matches = recent.map { it > 0 && abs(it - date.dayOfMonth) <= radius }
            val hits = matches.count { it }
            val latest = matches.takeLast(3).count { it }
            val older = recent.size - 3
            val shift =
                adaptive && older >= 3 && abs(latest * older - 3 * (hits - latest)) * 2 >= 3 * older
            coverage[key] = if (shift) (hits + latest) to (recent.size + 3) else hits to recent.size
        }
        return rank(candidates, budget, activity, true, coverage)
    }

    private fun <K : Any> rank(
        candidates: List<Pair<K, PersonalEstimate>>,
        budget: Int,
        activeMonths: Map<K, Int>,
        byDay: Boolean,
        history: Map<K, Pair<Int, Int>> = emptyMap(),
    ): List<PrefetchDecision<K>> {
        require(budget >= 0)
        val seen = HashSet<K>()
        val activity = IntArray(candidates.size)
        val thresholds = DoubleArray(candidates.size)
        val calibratedRates = DoubleArray(candidates.size)
        val scores = DoubleArray(candidates.size)
        val reasons = Array(candidates.size) { PrefetchReason.NO_DATE }
        val ranked = mutableListOf<Int>()
        candidates.forEachIndexed { i, (key, estimate) ->
            require(seen.add(key)) { "Duplicate prefetch key" }
            val probability = estimate.probability
            require(probability == null || probability in 0.0..1.0)
            val date = estimate.date ?: return@forEachIndexed
            require(YearMonth.from(date) == month)
            val count = activeMonths[key]
            require(count == null || count in 1..12)
            activity[i] = count ?: 0
            val coverage = conditional[band(date) * 13 + activity[i]]
            thresholds[i] = breakEven / coverage
            if (probability == null) {
                reasons[i] = PrefetchReason.NO_PROBABILITY
                return@forEachIndexed
            }
            val calibrated =
                if (count == null) probability
                else (observed[count] + 20 * probability) / (issued[count] + 20)
            calibratedRates[i] = calibrated
            scores[i] = calibrated * coverage
            reasons[i] = PrefetchReason.LOW_VALUE
            if (scores[i] > breakEven) ranked.add(i)
        }
        val priority = if (byDay) scores.copyOf() else scores
        if (byDay) {
            for (i in ranked) {
                val (key, estimate) = candidates[i]
                val base = scores[i] * dayWeights[checkNotNull(estimate.date).dayOfMonth]
                val prior = history[key]
                priority[i] =
                    if (prior == null) base else (6.0 * base + prior.first) / (6.0 + prior.second)
            }
        }
        ranked.sortWith(compareByDescending<Int> { priority[it] }.thenByDescending { activity[it] })
        ranked.forEachIndexed { rank, index ->
            reasons[index] = if (rank < budget) PrefetchReason.SELECTED else PrefetchReason.BUDGET
        }
        return candidates.mapIndexed { i, (key, estimate) ->
            val date = estimate.date
            val selected = date?.takeIf { reasons[i] == PrefetchReason.SELECTED }
            PrefetchDecision(
                key,
                reasons[i],
                if (date == null || estimate.probability == null) null else scores[i],
                if (date == null || estimate.probability == null) null else calibratedRates[i],
                date?.let { thresholds[i] },
                selected?.let { month.atDay(maxOf(1, it.dayOfMonth - radius)) },
                selected?.let { month.atDay(minOf(month.lengthOfMonth(), it.dayOfMonth + radius)) },
            )
        }
    }
}
