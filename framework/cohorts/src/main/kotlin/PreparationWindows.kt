package io.github.balus13.cacheoncue.cohorts

import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.Tier
import java.time.*

/** A civil-time window. Overnight intervals end on the next local date. */
data class PreparationWindow(
    val daysBefore: Int,
    val tier: Tier,
    val start: LocalTime = LocalTime.of(1, 0),
    val end: LocalTime = LocalTime.of(5, 0),
) {
    init {
        require(daysBefore >= 1 && start != end)
    }

    fun resolve(target: LocalDate, zone: ZoneId, cutoff: Instant): Pair<Instant, Instant>? {
        val date = target.minusDays(daysBefore.toLong())
        val endDate = if (end < start) date.plusDays(1) else date
        val due = date.atTime(start).atZone(zone).toInstant()
        val deadline = endDate.atTime(end).atZone(zone).toInstant()
        if (deadline <= cutoff || deadline <= due) {
            return null
        }
        return due to deadline
    }
}

class PreparationWindows(
    windows: List<PreparationWindow> =
        listOf(PreparationWindow(3, Tier.BACKING), PreparationWindow(1, Tier.HOT))
) {
    private val ordered = windows.sortedByDescending { it.daysBefore }

    init {
        require(ordered.map { it.daysBefore }.distinct().size == ordered.size)
    }

    /** Resolve zone rules once per batch. Skip a collapsed spring-forward interval. */
    fun <K : Any, P : Any> plan(batch: Batch<K, P>, cutoff: Instant): Sequence<Preparation<K>> =
        sequence {
            val group = batch.cohort
            for (window in ordered) {
                val (due, deadline) = window.resolve(group.date, group.zone, cutoff) ?: continue
                for (key in batch.members) {
                    yield(Preparation(key, window.tier, due, deadline))
                }
            }
        }
}
