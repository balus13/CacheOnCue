package io.github.balus13.cacheoncue.adaptive

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class SignalPlanTest {
    private val start = Instant.parse("2026-05-01T00:00:00Z")
    private val last = start.minusSeconds(1)
    private val end = start.plusSeconds(31 * 86400)
    private val baseline = SignalBaseline("a", last, 100, 10, 96, 9, 0, 1500)
    private val good = SignalEvidence("a", last, 100, 51)
    private val may = YearMonth.of(2026, 5)

    private fun plan(b: SignalBaseline = baseline) = SignalPlan<Int>(b, start, end) { "a" }

    private val p = plan()

    private fun offer(k: Int) = p.offer(k, may.atDay(1), ZoneOffset.UTC, good, true)!!

    @Test
    fun history() {
        assertNull(p.estimate(may, listOf(0, 4, 5), false))
        assertNull(p.estimate(may, listOf(4, 4, 4), true))
        assertNull(p.estimate(may, listOf(4, 18, 22), false))
        assertEquals(may.atDay(31), p.estimate(may, listOf(28, 31, 30), false))
        assertEquals(may.atDay(1), p.estimate(may, listOf(28, 1, 2), false))
        assertEquals(may.atDay(12), p.estimate(may, listOf(10, 11, 13), false))
        assertEquals(
            LocalDate.of(2024, 2, 29),
            p.estimate(YearMonth.of(2024, 2), listOf(30, 31, 31), false),
        )
        assertThrows(IllegalArgumentException::class.java) {
            p.estimate(may, listOf(29, 20, 20), false)
        }
    }

    @Test
    fun evidence() {
        assertFalse(SignalEvidence("a", last, 100, 50).worthwhile(1, 1))
        assertFalse(SignalEvidence("a", last, 99, 99).worthwhile(1, 1))
        assertFalse(good.worthwhile(1, 2))
        assertTrue(good.worthwhile(1, 1))
        assertNull(
            p.offer(1, may.atDay(4), ZoneOffset.UTC, SignalEvidence("a", end, 101, 100), true)
        )
        assertThrows(IllegalArgumentException::class.java) {
            p.offer(1, may.atDay(4), ZoneOffset.UTC, SignalEvidence("b", last, 101, 100), true)
        }
    }

    @Test
    fun fallback() {
        for (b in
            listOf(
                baseline.copy(originMillis = 999),
                baseline.copy(signalPeak = 11),
                baseline.copy(signalCalls = 101),
                baseline.copy(signalWrong = 1),
                baseline.copy(closedAt = end),
                baseline.copy(closedAt = start.minusSeconds(63L * 86400)),
            )) {
            assertNull(plan(b).offer(1, may.atDay(4), ZoneOffset.UTC, good, true))
        }
        assertFalse(p.canUseSignals(false))
        assertFalse(baseline.accepts(98, 11, 0))
        assertFalse(baseline.accepts(101, 8, 0))
        assertFalse(baseline.accepts(80, 8, 1))
        assertTrue(baseline.accepts(100, 10, 0))
    }

    @Test
    fun guard() {
        val first = offer(1)
        val now = first.job.due
        assertEquals(start.plusSeconds(3600), now)
        assertEquals(Admission.DISABLED, p.claim(first, now, false, 0, 0))
        assertEquals(Admission.HOUR_LIMIT, p.claim(first, now, true, 80, 10))
        assertEquals(Admission.CYCLE_LIMIT, p.claim(first, now, true, 100, 0))
        assertEquals(Admission.OUTSIDE_WINDOW, p.claim(first, first.job.deadline, true, 0, 0))
        assertEquals(Admission.ACCEPTED, p.claim(first, now, true, 0, 0))
        assertEquals(Admission.DUPLICATE, p.claim(offer(1), now, true, 1, 1))
        assertThrows(IllegalArgumentException::class.java) { plan().claim(first, now, true, 0, 0) }
        assertEquals(Admission.ACCEPTED, p.claim(offer(2), now, true, 1, 1))
        assertEquals(Admission.HOUR_LIMIT, p.claim(offer(3), now, true, 2, 2))
        assertEquals(Admission.ACCEPTED, p.claim(offer(3), now.plusSeconds(3600), true, 2, 0))
        assertEquals(Admission.CYCLE_LIMIT, p.claim(offer(4), now.plusSeconds(3600), true, 3, 1))
    }
}
