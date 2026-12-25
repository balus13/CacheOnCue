package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class PeakWindowsTest {
    private val month = YearMonth.of(2024, 3)
    private val rows =
        listOf(
            PairedWindows.Input(month.atDay(5), List(6) { 5 }),
            PairedWindows.Input(month.atDay(14), listOf(18)),
            PairedWindows.Input(month.atDay(21), listOf(0)),
        )

    @Test
    fun revertsAllPairsAtDayBoundary() {
        val capped = PeakWindows.plan(month, rows, 1)
        assertEquals(1, capped.baselinePeak)
        assertEquals(2, capped.proposedPeak)
        assertTrue(capped.fallback)
        assertEquals(listOf(8, 17, 24), capped.windows.map { it.endInclusive.dayOfMonth })
        val open = PeakWindows.plan(month, rows, 2)
        assertFalse(open.fallback)
        assertEquals(listOf(6, 19, 24), open.windows.map { it.endInclusive.dayOfMonth })
        assertThrows(IllegalArgumentException::class.java) { PeakWindows.plan(month, rows, 0) }
        assertEquals(0, PeakWindows.plan(month, emptyList(), 0).baselinePeak)
    }

    @Test
    fun shadowScoresTheFeasibleAlternative() {
        val time = Instant.parse("2024-04-01T00:00:00Z")
        val observed = listOf(5, 18, 0)
        val shadow = WindowShadow("g", month, ZoneOffset.UTC, rows, 1)
        assertTrue(shadow.fallback)
        assertEquals(0, shadow.score(observed, time).wins)
        assertEquals(1, WindowShadow("g", month, ZoneOffset.UTC, rows).score(observed, time).wins)
    }
}
