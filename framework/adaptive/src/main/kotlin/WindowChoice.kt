package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.Tier
import java.time.*

/** One row per signed lead time for the same closed cohort, including no-shows. */
class WindowChoice private constructor(val source: String, val shift: Int, val closedAt: Instant) {
    companion object {
        /** Offsets -3 through +1 relative to the predicted local day. */
        fun select(
            rows: List<SignalEvidence>,
            benefit: Int,
            waste: Int,
            cancelled: List<Int> = List(5) { 0 },
        ): WindowChoice? {
            require(cancelled.size == 5 && benefit > 0 && waste > 0)
            require(rows.size == 5)
            val first = rows.first()
            require(
                rows.all {
                    it.source == first.source &&
                        it.closedAt == first.closedAt &&
                        it.opportunities == first.opportunities
                }
            )
            require(
                rows.indices.all { cancelled[it] in 0..(first.opportunities - rows[it].useful) }
            )
            // Keep the conservative eligibility test, credit only work cancelled before dispatch.
            val best =
                listOf(2, 1, 3, 0, 4)
                    .filter { rows[it].worthwhile(benefit, waste) }
                    .maxByOrNull {
                        val hits = rows[it].useful.toLong()
                        hits * benefit - (first.opportunities - hits - cancelled[it]) * waste
                    } ?: return null
            return WindowChoice(first.source, best - 3, first.closedAt)
        }
    }

    fun <K : Any> job(
        key: K,
        date: LocalDate,
        zone: ZoneId,
        start: Instant,
        end: Instant,
    ): Preparation<K>? {
        require(start < end)
        if (closedAt > start || closedAt < start.minus(Duration.ofDays(62))) return null
        val day =
            date
                .plusDays(shift.toLong())
                .coerceIn(date.withDayOfMonth(1), date.withDayOfMonth(date.lengthOfMonth()))
        val due = maxOf(start, day.atTime(1, 0).atZone(zone).toInstant())
        val deadline = minOf(end, day.atTime(5, 0).atZone(zone).toInstant())
        return if (due < deadline) Preparation(key, Tier.HOT, due, deadline) else null
    }
}

/** Explicit source limits, in payload preparations. Keep metadata capacity separate. */
class SourceWindows<K : Any>(
    private val baseline: SignalBaseline,
    private val start: Instant,
    private val end: Instant,
    cycleLimit: Int,
    hourLimit: Int,
    private val partition: (K) -> String,
) {
    private val budget =
        DispatchBudget(baseline.source, start, end, cycleLimit, hourLimit, partition)
    private val enabled =
        baseline.closedAt <= start &&
            baseline.closedAt >= start.minus(Duration.ofDays(62)) &&
            baseline.accepts(baseline.signalCalls, baseline.signalPeak, baseline.signalWrong) &&
            baseline.originMillis >= 1000

    fun claim(
        key: K,
        date: LocalDate,
        zone: ZoneId,
        choice: WindowChoice,
        now: Instant,
        confirmationAvailable: Boolean,
    ): Admission {
        require(choice.source == baseline.source && partition(key) == baseline.source)
        if (!enabled || !confirmationAvailable) return Admission.DISABLED
        val job = choice.job(key, date, zone, start, end) ?: return Admission.DISABLED
        return budget.claim(job, now, PrefetchProfile.ECONOMY)
    }
}
