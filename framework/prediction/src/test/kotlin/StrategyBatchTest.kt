package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class StrategyBatchTest {
    private val month = YearMonth.of(2024, 2)
    private val empty = StrategyBatch(month, ZoneOffset.UTC)

    private fun group(n: Int, m: YearMonth = month) =
        StrategyBatch.Replacement(
            List(n) { PairedWindows.Input(m.atDay(12), List(6) { 11 }) },
            emptyList(),
        )

    @Test
    fun replacesWholeGroupsAndPreservesOlderSnapshots() {
        val first =
            empty.update(mapOf("a" to group(4), "b" to group(25), "c" to group(1)), emptySet())
        val second = first.update(mapOf("b" to group(9)), setOf("c"))
        assertSame(first.groups["a"], second.groups["a"])
        assertEquals(25, first.groups.getValue("b").baseline.size)
        assertEquals(9, second.groups.getValue("b").baseline.size)
        assertEquals(setOf("a", "b"), second.groups.keys)
        assertSame(second, second.update(emptyMap(), emptySet()))
        assertThrows(UnsupportedOperationException::class.java) {
            (second.groups as MutableMap<*, *>).clear()
        }
    }

    @Test
    fun rejectsAmbiguousOrInvalidChanges() {
        val first = empty.update(mapOf("a" to group(3)), emptySet())
        assertThrows(IllegalArgumentException::class.java) {
            first.update(mapOf("a" to group(2)), setOf("a"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            first.update(mapOf("a" to group(4), "b" to group(5, month.plusMonths(1))), emptySet())
        }
        assertEquals(3, first.groups.getValue("a").baseline.size)
    }
}
