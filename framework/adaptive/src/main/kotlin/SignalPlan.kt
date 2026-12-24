package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.Tier
import java.time.*

/** Complete matched historical traces for one source, including background traffic. */
data class SignalBaseline(
    val source: String,
    val closedAt: Instant,
    val swrCalls: Int,
    val swrPeak: Int,
    val signalCalls: Int,
    val signalPeak: Int,
    val signalWrong: Int,
    val originMillis: Int,
) {
    init {
        require(source.isNotBlank() && originMillis >= 0 && signalWrong >= 0)
        require(swrPeak in 1..swrCalls && signalPeak in 1..signalCalls)
    }

    /** Reject a completed trial even if average traffic hides a single peak. */
    fun accepts(calls: Int, peak: Int, wrong: Int): Boolean =
        calls in 1..swrCalls && peak in 1..minOf(calls, swrPeak) && wrong == 0
}

/** A closed sample must count non-visits, missed windows and invalidated preparations as misses. */
class SignalEvidence(
    val source: String,
    val closedAt: Instant,
    val opportunities: Int,
    val useful: Int,
) {
    init {
        require(source.isNotBlank() && useful in 0..opportunities)
    }

    fun worthwhile(benefit: Int, waste: Int): Boolean {
        require(benefit > 0 && waste > 0)
        return opportunities >= 100 &&
            useful.toLong() * benefit > (opportunities - useful).toLong() * waste
    }
}

/**
 * Optional single-tier preparation. One owner per source and cycle. Requires authoritative,
 * gap-free invalidation and an independently approved refresh policy. Never blocks demand.
 */
class SignalPlan<K : Any>(
    private val baseline: SignalBaseline,
    private val start: Instant,
    private val end: Instant,
    private val partition: (K) -> String,
) {
    private val allowed =
        baseline.closedAt <= start &&
            baseline.closedAt >= start.minus(Duration.ofDays(62)) &&
            baseline.accepts(baseline.signalCalls, baseline.signalPeak, baseline.signalWrong)

    val cycleLimit = ((baseline.swrCalls - baseline.signalCalls).coerceAtLeast(0) * 3L / 4).toInt()
    val hourLimit = baseline.swrPeak / 5
    private val budget =
        DispatchBudget(baseline.source, start, end, cycleLimit, hourLimit, partition)

    fun canUseSignals(healthy: Boolean): Boolean = allowed && healthy

    /** The last three complete months, oldest first. Zero denotes a missing payment. */
    fun estimate(month: YearMonth, days: List<Int>, excluded: Boolean): LocalDate? {
        require(days.size == 3)
        val lengths = (3L downTo 1L).map { month.minusMonths(it).lengthOfMonth() }
        require(days.indices.all { days[it] in 0..lengths[it] })
        if (excluded || days.contains(0)) return null
        val spread = days.max() - days.min()
        val edge = days.indices.all { lengths[it] - days[it] <= 2 }
        val values =
            days.indices.map {
                if (edge) month.lengthOfMonth() - (lengths[it] - days[it])
                else if (spread > 7 && days[it] > 24) days[it] - lengths[it] else days[it]
            }
        if (values.max() - values.min() > 7) return null
        val weighted = values[0] + 2 * values[1] + 3 * values[2]
        val d =
            if (weighted <= 0) month.lengthOfMonth() + Math.floorDiv(weighted + 3, 6)
            else (weighted + 3) / 6
        return month.atDay(d.coerceIn(1, month.lengthOfMonth()))
    }

    class Offer<K : Any> internal constructor(val job: Preparation<K>, internal val owner: Any)

    private val owner = Any()

    /** Each eligible key gets a single HOT window. No retry of a charged claim. */
    fun offer(
        key: K,
        date: LocalDate,
        zone: ZoneId,
        sample: SignalEvidence,
        healthy: Boolean,
    ): Offer<K>? {
        require(partition(key) == baseline.source && sample.source == baseline.source)
        if (
            !canUseSignals(healthy) ||
                baseline.originMillis < 1000 ||
                cycleLimit == 0 ||
                hourLimit == 0
        )
            return null
        if (
            sample.closedAt > start ||
                sample.closedAt < start.minus(Duration.ofDays(62)) ||
                !sample.worthwhile(1, 1)
        )
            return null
        val day = date.minusDays(1).coerceAtLeast(date.withDayOfMonth(1))
        val due = maxOf(start, day.atTime(1, 0).atZone(zone).toInstant())
        val deadline = minOf(end, day.atTime(5, 0).atZone(zone).toInstant())
        return if (deadline > due) Offer(Preparation(key, Tier.HOT, due, deadline), owner) else null
    }

    /** Recheck the signal and observed traffic immediately before dispatch. */
    @Synchronized
    fun claim(
        offer: Offer<K>,
        now: Instant,
        healthy: Boolean,
        cycleCalls: Int,
        hourCalls: Int,
    ): Admission {
        require(offer.owner === owner)
        val job = offer.job
        require(cycleCalls >= 0 && hourCalls in 0..cycleCalls)
        if (!canUseSignals(healthy) || baseline.originMillis < 1000 || job.tier != Tier.HOT)
            return Admission.DISABLED
        if (cycleCalls >= baseline.swrCalls) return Admission.CYCLE_LIMIT
        if (hourCalls >= baseline.swrPeak) return Admission.HOUR_LIMIT
        return budget.claim(job, now, PrefetchProfile.ECONOMY)
    }
}
