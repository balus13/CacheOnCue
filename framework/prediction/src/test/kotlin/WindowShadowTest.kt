package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class WindowShadowTest {
    private val month = YearMonth.of(2024, 2)
    private val zone = ZoneId.of("America/New_York")
    private val closed = Instant.parse("2024-03-01T05:00:00Z")
    private val rows =
        listOf(9, 14).map { d -> PairedWindows.Input(month.atDay(10), List(6) { d }) }

    @Test
    fun shadowKeepsBaselineAndScoresOnlyFinalizedDays() {
        val shadow = WindowShadow("a", month, zone, rows)
        assertEquals(listOf(13, 13), shadow.baseline.map { it.endInclusive.dayOfMonth })
        val result = shadow.score(listOf(12, 15), closed)
        assertEquals(1, result.baselineHits)
        assertEquals(1, result.proposedHits)
        assertEquals(1, result.wins)
        assertEquals(1, result.losses)
        assertEquals(0, shadow.score(listOf(0, 0), closed).proposedHits)
        assertThrows(IllegalArgumentException::class.java) {
            shadow.score(listOf(9, 14), closed.minusNanos(1))
        }
        for (days in listOf(listOf(1), listOf(-1, 0), listOf(30, 12))) {
            assertThrows(IllegalArgumentException::class.java) { shadow.score(days, closed) }
        }
    }
}
