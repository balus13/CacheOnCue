package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class RiskShadowTest {
    private val month = YearMonth.of(2024, 2)
    private val closed = Instant.parse("2024-03-01T00:00:00Z")

    private fun plan(vararg histories: List<Int>) =
        RiskShadow(
            "g",
            month,
            ZoneOffset.UTC,
            histories.map { PairedWindows.Input(month.atDay(10), it) },
        )

    private val a = List(6) { 9 }

    @Test
    fun scoresWithoutMovingServingDates() {
        for (w in 1..2) {
            val trial = plan(a, List(6) { 13 + w })
            assertEquals(w, trial.width)
            assertEquals(2, trial.moved)
            assertEquals(13, trial.baseline.first().endInclusive.dayOfMonth)
            assertEquals(1, trial.score(listOf(9, 13 + w), closed).wins)
            assertThrows(IllegalArgumentException::class.java) {
                trial.score(listOf(9, 14), closed.minusNanos(1))
            }
        }
    }

    @Test
    fun adaptiveIsExplicitAndAllowsShortRecipientHistory() {
        val rows = listOf(a, listOf(14)).map { PairedWindows.Input(month.atDay(10), it) }
        val adaptive = RiskShadow("g", month, ZoneOffset.UTC, rows, RiskShadow.Mode.ADAPTIVE)
        assertEquals(1, adaptive.width)
        assertEquals(1, adaptive.score(listOf(9, 14), closed).wins)
        assertEquals(0, plan(a, listOf(14)).width)
    }

    @Test
    fun avoidsWeakSupportAndTies() {
        assertEquals(0, plan(a, listOf(14, 10, 10, 10, 10, 10)).width)
        assertEquals(0, plan(a, listOf(14, 14, 14, 14, 14, 0)).width)
        assertEquals(0, plan(a, a, List(6) { 14 }).width)
        assertEquals(0, plan().width)
        assertEquals(0, plan(a, List(6) { 14 }, a + 14, a + 15).width)
    }
}
