package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class HistoryGateTest {
    private val month = YearMonth.of(2026, 1)
    private val zone = ZoneId.of("America/New_York")
    private val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()

    private fun row(age: Long, gain: Int = 1, known: Instant = cutoff) =
        HistoryComparison(month.minusMonths(age), known, 10, 5, 5 + gain)

    private fun gate(vararg rows: HistoryComparison) =
        HistoryGate.preferRecent(month, zone, rows.toList())

    @Test
    fun requiresRepeatedWinsAndNetImprovement() {
        assertFalse(gate())
        assertFalse(gate(row(1, 5)))
        assertTrue(gate(row(2), row(1)))
        assertFalse(gate(row(1), row(2), row(3, -1)))
    }

    @Test
    fun ignoresUnavailableEvidence() {
        assertFalse(gate(row(2), row(4), row(0), row(1, 1, cutoff.plusNanos(1))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateMonth() {
        gate(row(1), row(1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun prematureOutcome() {
        gate(row(1, 1, cutoff.minusNanos(1)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun impossibleCount() {
        row(1, 6)
    }
}
