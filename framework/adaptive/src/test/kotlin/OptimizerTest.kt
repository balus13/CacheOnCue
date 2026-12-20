package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.prediction.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

internal val segment = Segment("tenant", ZoneOffset.UTC, "regular")
internal val start = Instant.parse("2026-12-20T00:00:00Z")
internal val next = Instant.parse("2027-01-25T00:00:00Z")
internal val end = Instant.parse("2027-02-01T00:00:00Z")

internal fun visit(day: Int) = LocalDate.of(2027, 1, day).atStartOfDay(ZoneOffset.UTC).toInstant()

internal fun candidates(
    month: Int = 1,
    days: List<Int> = listOf(12, 10, 11),
    s: Segment<String> = segment,
    at: Instant = if (month == 1) start else next,
) =
    Candidates(
        s,
        at,
        Estimate.entries.associateWith { LocalDate.of(2027, month, days[it.ordinal]) },
    )

internal fun training(days: List<Int?>, s: Segment<String> = segment): Feedback<String> {
    val book = Feedback(s)
    val original = AdaptiveOptimizer().decide(candidates(s = s), book)
    days.forEachIndexed { i, d ->
        val time = d?.let { visit(it) }
        book.record("t$i", original, time, time ?: end)
    }
    return book
}

class OptimizerTest {
    private val engine = AdaptiveOptimizer()

    @Test
    fun coldStartAndThreshold() {
        val decision = engine.decide(candidates(2), training(List(5) { 10 }))
        assertEquals(Estimate.MEAN, decision.method)
        assertEquals(12, decision.date.dayOfMonth)
        assertTrue(Reason.COLD_START in decision.explanation.reasons)
    }

    @Test
    fun pairedScoresAndSwitch() {
        val decision = engine.decide(candidates(2), training(List(6) { 10 }))
        assertEquals(Estimate.MEDIAN, decision.method)
        assertTrue(Reason.SWITCHED in decision.explanation.reasons)
        assertEquals(6, decision.explanation.previousMisses)
        assertEquals(listOf(0, 6, 0), decision.explanation.scores.map { it.exact })
        assertEquals(listOf(0, 6, 6), decision.explanation.scores.map { it.withinOneDay })
        assertEquals(2.0, decision.explanation.scores.first().meanAbsoluteError!!, 0.0)
    }

    @Test
    fun recencyWinsForIntermediateVisit() {
        val decision = engine.decide(candidates(2), training(List(6) { 11 }))
        assertEquals(Estimate.RECENCY, decision.method)
        assertEquals(6, decision.explanation.previousWithinOneDay)
    }

    @Test
    fun driftUsesRecentVisits() {
        val decision = engine.decide(candidates(2), training(List(6) { 10 } + List(6) { 12 }))
        assertEquals(Estimate.MEAN, decision.method)
        assertTrue(Reason.DRIFT in decision.explanation.reasons)
        assertEquals(6, decision.explanation.scoredVisits)
        assertEquals(12, decision.explanation.knownOutcomes)
    }

    @Test
    fun correctionIsBoundedByPolicyAndMonth() {
        val book = training(List(8) { 21 })
        val decision = engine.decide(candidates(2), book)
        assertEquals(2, decision.explanation.adjustmentDays)
        val nearEnd = engine.decide(candidates(2, listOf(28, 27, 26)), book)
        assertEquals(28, nearEnd.date.dayOfMonth)
        assertTrue(Reason.MONTH_CLAMP in nearEnd.explanation.reasons)
        val early = engine.decide(candidates(2), training(List(8) { 4 }))
        assertEquals(-2, early.explanation.adjustmentDays)
    }

    @Test
    fun futureAndLateFeedbackAreExcludedUntilKnown() {
        val book = Feedback(segment)
        val decision = engine.decide(candidates(), book)
        book.record("a", decision, visit(12), end)
        assertEquals(0, engine.decide(candidates(2), book).explanation.knownOutcomes)
        assertEquals(1, engine.decide(candidates(2, at = end), book).explanation.knownOutcomes)
        assertThrows(IllegalArgumentException::class.java) {
            book.record("b", decision, null, next)
        }
        assertThrows(IllegalArgumentException::class.java) {
            book.record("c", decision, visit(12), visit(10))
        }
    }

    @Test
    fun replayAndConflict() {
        val book = Feedback(segment)
        val decision = engine.decide(candidates(), book)
        assertEquals(Receipt.ACCEPTED, book.record("a", decision, visit(12), next))
        assertEquals(Receipt.DUPLICATE, book.record("a", decision, visit(12), next))
        assertThrows(IllegalArgumentException::class.java) {
            book.record("a", decision, visit(11), next)
        }
        assertEquals(1, book.size)
    }

    @Test
    fun boundedRetentionWithIdenticalTimestamps() {
        val book = Feedback(segment, 2)
        val decision = engine.decide(candidates(), book)
        for (id in listOf("a", "b", "c", "d")) {
            assertEquals(Receipt.ACCEPTED, book.record(id, decision, visit(10), next))
        }
        assertEquals(Receipt.TOO_OLD, book.record("a", decision, visit(10), next))
        assertEquals(2, book.size)
        assertThrows(IllegalArgumentException::class.java) { engine.decide(candidates(), book) }
    }

    @Test
    fun pluggableSelectorAndSwitchMargin() {
        val book = training(List(6) { 10 })
        assertEquals(
            Estimate.MEAN,
            AdaptiveOptimizer(selector = MinimumError(2.1)).decide(candidates(2), book).method,
        )
        val custom = AdaptiveOptimizer(selector = ModelSelector { Estimate.RECENCY })
        assertEquals(Estimate.RECENCY, custom.decide(candidates(2), book).method)
    }

    @Test
    fun segmentIsolationAndExclusion() {
        val other = segment.copy(group = "different")
        val book = Feedback(segment)
        assertThrows(IllegalArgumentException::class.java) {
            engine.decide(candidates(s = other), book)
        }
        assertNull(Candidates.evaluate(segment, start) { Prediction.Skipped(Exclusion.OVERDUE) })
        assertFalse(segment.toString().contains("tenant"))
        assertThrows(IllegalArgumentException::class.java) {
            Candidates(segment, start, emptyMap())
        }
    }

    @Test
    fun avoidMovingAnAlreadyCoveredWindow() {
        val history = training(listOf(13, 13, 12, 13, 11, 13))
        val fixed = engine.decide(candidates(2), history)
        assertEquals(12, fixed.date.dayOfMonth)
        assertTrue(Reason.WITHIN_TOLERANCE in fixed.explanation.reasons)
        val exact = AdaptiveOptimizer(Policy(correctionToleranceDays = 0))
        assertEquals(13, exact.decide(candidates(2), history).date.dayOfMonth)
        assertThrows(IllegalArgumentException::class.java) { Policy(correctionToleranceDays = -1) }
    }
}
