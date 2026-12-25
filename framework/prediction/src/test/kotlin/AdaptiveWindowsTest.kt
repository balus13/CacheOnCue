package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AdaptiveWindowsTest {
    private val month = YearMonth.of(2024, 2)
    private val zone = ZoneId.of("America/New_York")
    private val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
    private val day = month.atDay(10)

    private fun row(actual: Int?, age: Long = 1, activity: Int = 4): PrefetchOutcome {
        val period = month.minusMonths(age)
        return PrefetchOutcome(period.atDay(12), actual?.let(period::atDay), cutoff, activity)
    }

    private fun fit(rows: List<PrefetchOutcome>) = AdaptiveWindows(month, zone, rows)

    @Test
    fun poolRequiresClosedSupport() {
        val rows = List(19) { row(15) }
        val excluded =
            listOf(row(null), row(15, 4), row(15, 0), row(15).copy(knownAt = cutoff.plusSeconds(1)))
        assertEquals(day, fit(rows + excluded).pooledCenter(day, day))
        assertEquals(day.plusDays(2), fit(rows + row(15)).pooledCenter(day, day))
        assertThrows(IllegalArgumentException::class.java) {
            fit(listOf(row(15).copy(knownAt = cutoff.minusSeconds(1))))
        }
    }

    @Test
    fun preservesEdgesAndValidatesInput() {
        val model = fit(List(40) { row(13) })
        for (d in 1..29) {
            val original = month.atDay(d)
            val advised = model.pooledCenter(original, original)
            if (d !in 4..26) assertEquals(original, advised)
            else assertTrue(advised.dayOfMonth in maxOf(4, d - 3)..minOf(26, d + 3))
        }
        assertThrows(IllegalArgumentException::class.java) {
            model.pooledCenter(day, day.plusMonths(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            model.pooledCenter(day, day.plusDays(4))
        }
        assertThrows(IllegalArgumentException::class.java) {
            model.pooledCenter(month.atDay(4), month.atDay(3))
        }
    }

    @Test
    fun driftRequiresARecentAndOlderCohort() {
        val past = List(60) { row(7, 2) }
        val recent = List(20) { row(15) }
        assertEquals(day, fit(past + recent.drop(1)).driftCenter(day, day))
        assertEquals(day, fit(past + recent).pooledCenter(day, day))
        assertEquals(day.plusDays(2), fit(past + recent).driftCenter(day, day))
        assertEquals(day, fit(past + List(20) { row(7) }).driftCenter(day, day))
    }

    @Test
    fun sparsePoolDoesNotChangeMatureKeys() {
        val sparse = List(20) { row(15) }
        val model = fit(sparse + List(60) { row(7, activity = 9) })
        assertEquals(day.plusDays(2), model.activityCenter(day, day, 5))
        assertEquals(day, model.activityCenter(day, day, 6))
        assertThrows(IllegalArgumentException::class.java) { model.activityCenter(day, day, 0) }
        assertNull(fit(sparse.drop(1)).provisionalCenter(listOf(9, 10)))
        assertEquals(day.plusDays(2), model.provisionalCenter(listOf(9, 10)))
        assertNull(model.provisionalCenter(listOf(0, 10)))
        assertNull(model.provisionalCenter(listOf(6, 10)))
        assertThrows(IllegalArgumentException::class.java) {
            model.provisionalCenter(listOf(32, 10))
        }
    }

    @Test
    fun costGuardIncludesNonReturnsAndAbstainsOnSmallPools() {
        val empty = List(40) { row(null) }
        assertTrue(fit(empty.drop(1)).retainLoad(day, day, 4, 2.0, 1.0))
        assertFalse(fit(empty).retainLoad(day, day, 4, 2.0, 1.0))
        val mixed = fit(empty + List(10) { row(10) })
        assertTrue(mixed.retainLoad(day, day, 4, 4.0, 1.0))
        assertFalse(mixed.retainLoad(day, day, 4, 1.0, 1.0))
        assertThrows(IllegalArgumentException::class.java) {
            mixed.retainLoad(day, day, 4, Double.NaN, 1.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            mixed.retainLoad(day, day, 4, 1.0, 0.0)
        }
    }

    @Test
    fun edgeWindowsDoNotWrap() {
        val first = month.atDay(1)
        val pool = fit(List(45) { row(10).copy(forecast = month.minusMonths(1).atDay(1)) })
        assertFalse(pool.retainLoad(first, first, 4, 2.0, 1.0))
    }
}
