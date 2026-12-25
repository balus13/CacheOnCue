package io.github.balus13.cacheoncue.prediction

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class CohortProfileTest {
    private fun row(day: Int, count: Int = 6) =
        PairedWindows.Input(LocalDate.of(2024, 1, day), List(count) { 1 })

    @Test
    fun classifiesWithoutOutcomes() {
        val full = List(10) { row(1) }
        val sparse = List(10) { row(31, 5) }
        assertEquals(CohortProfile.Pattern.SMALL, CohortProfile(full).pattern)
        assertEquals(CohortProfile.Pattern.IRREGULAR, CohortProfile(sparse + sparse).pattern)
        assertEquals(CohortProfile.Pattern.CONCENTRATED, CohortProfile(full + full).pattern)
        val balanced = CohortProfile(sparse + full)
        assertEquals(CohortProfile.Pattern.REGULAR, balanced.pattern)
        assertEquals(listOf(10, 0, 0, 0, 10), balanced.bins)
        assertEquals(10, balanced.complete)
    }
}
