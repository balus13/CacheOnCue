package io.github.balus13.cacheoncue.prediction

import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PairedWindowsTest {
    private val month = YearMonth.of(2024, 2)

    private fun row(day: Int) = PairedWindows.Input(month.atDay(10), List(6) { day })

    private fun ends(vararg inputs: PairedWindows.Input) =
        PairedWindows.plan(month, inputs.toList()).map { it.endInclusive.dayOfMonth }

    @Test
    fun matchesWholeTiesOnly() {
        assertEquals(listOf(11, 15), ends(row(9), row(14)))
        assertEquals(listOf(13, 13, 13), ends(row(9), row(9), row(14)))
        assertEquals(listOf(13, 13, 13), ends(row(9), row(14), row(14)))
        assertEquals(listOf(11, 11, 15, 15), ends(row(9), row(9), row(14), row(14)))
        assertEquals(listOf(13, 13), ends(row(0), row(14)))
        assertTrue(ends().isEmpty())
    }

    @Test
    fun validatesAndSnapshotsEvidence() {
        for (bad in listOf(emptyList(), listOf(-1), listOf(32), List(13) { 1 })) {
            assertThrows(IllegalArgumentException::class.java) {
                PairedWindows.Input(month.atDay(1), bad)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairedWindows.plan(month.plusMonths(1), listOf(row(9)))
        }
        val history = MutableList(6) { 9 }
        val input = PairedWindows.Input(month.atDay(10), history)
        history.clear()
        assertEquals(listOf(11, 15), ends(input, row(14)))
    }

    @Test
    fun calendarAndOrder() {
        val rng = Random(212)
        for (offset in 0L..12L) {
            val m = month.plusMonths(offset)
            val last = m.lengthOfMonth()
            val inputs =
                List(500) {
                    val center = rng.nextInt(1, last + 1)
                    val days =
                        if (it % 3 == 0) List(6) { center }
                        else List(rng.nextInt(1, 13)) { rng.nextInt(32) }
                    PairedWindows.Input(m.atDay(center), days)
                }
            val base = PairedWindows.plan(m, inputs)
            val order = inputs.indices.shuffled(rng)
            val shuffled = PairedWindows.plan(m, order.map { inputs[it] })
            var delta = 0
            for ((i, j) in order.withIndex()) {
                val window = base[j]
                assertEquals(window.start, shuffled[i].start)
                assertEquals(window.endInclusive, shuffled[i].endInclusive)
                val c = inputs[j].center.dayOfMonth
                assertEquals(m.atDay(maxOf(1, c - 3)), window.start)
                assertTrue(window.endInclusive in window.start..m.atEndOfMonth())
                delta += window.endInclusive.dayOfMonth - minOf(last, c + 3)
            }
            assertEquals(0, delta)
        }
    }
}
