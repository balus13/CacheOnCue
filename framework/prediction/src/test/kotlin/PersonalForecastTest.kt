package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class PersonalForecastTest {
    private val month = YearMonth.of(2024, 2)
    private val zone = ZoneId.of("America/New_York")
    private val start = month.atDay(1).atStartOfDay(zone).toInstant()

    private fun history(days: List<Int> = listOf(2, 2, 2)) = PersonalHistory(month, days)

    private fun result(day: Int) = MonthlyEstimate(month.atDay(day), null, MonthlyRule.CENTER)

    private fun outcome(
        day: Int?,
        age: Long = 1,
        days: List<Int> = listOf(2, 2, 2),
    ): PersonalOutcome {
        val past = month.minusMonths(age)
        return PersonalOutcome(PersonalHistory(past, days), day?.let(past::atDay), start)
    }

    private fun fit(rows: List<PersonalOutcome>) = PersonalForecast.fit(month, zone, rows)

    @Test
    fun respectsLocalCutoffAndClosedMonths() {
        val rows =
            listOf(
                outcome(1),
                outcome(null, 2),
                outcome(null, 3),
                outcome(null, 4),
                outcome(null, 0),
                outcome(null).copy(knownAt = start.plusNanos(1)),
            )
        val sample = fit(rows)
        assertEquals(0.5, checkNotNull(sample.pooledProbability), 1e-10)
        assertThrows(IllegalArgumentException::class.java) {
            fit(listOf(outcome(null).copy(knownAt = start.minusNanos(1))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            outcome(1).copy(actual = month.atDay(1))
        }
    }

    @Test
    fun keepsAbstentionSeparateFromReturnProbability() {
        val old = listOf(1, 0, 0)
        val fit = fit(List(50) { outcome(2) } + List(50) { outcome(null, 1, old) })
        val absent = fit.estimate(history(old), null)
        assertNull(absent.date)
        assertTrue(checkNotNull(absent.probability) in 0.0..0.2)
        assertTrue(checkNotNull(fit.estimate(history(), null).probability) > 0.8)
        assertNull(fit(emptyList()).estimate(history(), result(5)).probability)
    }

    @Test
    fun recencyAndSeasonality() {
        val yearly = MutableList(24) { 0 }
        yearly[0] = 5
        yearly[12] = 7
        yearly[23] = 1
        val stable = history(yearly)
        assertTrue(stable.seasonal)
        assertEquals(24, stable.depth)
        val changed = history(List(21) { 20 } + listOf(1, 2, 3))
        assertTrue(changed.shifted)
        assertFalse(changed.seasonal)
        assertEquals(3, changed.depth)
        val weighted = history(List(9) { 15 } + listOf(2, 2, 2))
        assertEquals(0, weighted.timing)
        assertEquals(0, history(listOf(6, 6, 5, 3, 3, 3)).timing)
    }

    @Test
    fun adjustsOnlyWithSupport() {
        val rows = List(100) { outcome(1) }
        assertEquals(month.atDay(5), fit(rows.drop(1)).estimate(history(), result(5)).date)
        assertEquals(month.atDay(3), fit(rows).estimate(history(), result(5)).date)
        assertEquals(month.atDay(1), fit(rows).estimate(history(), result(1)).date)
        assertEquals(month.atDay(5), fit(rows).estimate(history(listOf(9, 9, 9)), result(5)).date)
        assertEquals(
            month.atDay(29),
            fit(List(100) { outcome(31) }).estimate(history(), result(29)).date,
        )
    }

    @Test
    fun validatesSnapshot() {
        assertThrows(IllegalArgumentException::class.java) { history(listOf(0, 0, 0)) }
        assertThrows(IllegalArgumentException::class.java) { history(List(25) { 1 }) }
        assertThrows(IllegalArgumentException::class.java) {
            PersonalHistory(YearMonth.of(2023, 3), listOf(29))
        }
        assertThrows(IllegalArgumentException::class.java) {
            fit(emptyList()).estimate(PersonalHistory(month.minusMonths(1), listOf(1)), null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            fit(emptyList())
                .estimate(history(), result(2).copy(date = month.minusMonths(1).atDay(1)))
        }
    }
}
