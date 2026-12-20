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
                val date = group.date.minusDays(window.daysBefore.toLong())
                val endDate = if (window.end < window.start) date.plusDays(1) else date
                val due = date.atTime(window.start).atZone(group.zone).toInstant()
                val deadline = endDate.atTime(window.end).atZone(group.zone).toInstant()
                if (deadline <= cutoff || deadline <= due) {
                    continue
                }
                for (key in batch.members) {
                    yield(Preparation(key, window.tier, due, deadline))
                }
            }
        }
}
