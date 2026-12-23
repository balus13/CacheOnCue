package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class MonthlyCalibrationTest {
    private val month = YearMonth.of(2024, 2)
    private val zone = ZoneId.of("America/New_York")
    private val start = month.atDay(1).atStartOfDay(zone).toInstant()

    private fun date(day: Int) = month.minusMonths(1).atDay(day)

    private fun prediction(day: Int) = Prediction.Expected(month.atDay(day), zone, null, 1, 3)

    private val model = MonthlyCalibration.fit(month, List(100) { date(8) })

    @Test
    fun medianAndBounds() {
        val data = List(50) { date(10) } + List(50) { month.minusMonths(3).atDay(6) }
        assertEquals(6, MonthlyCalibration.fit(month, data).medianDay)
        val small = MonthlyCalibration.fit(month, data.drop(1) + month.minusMonths(4).atDay(1))
        assertNull(small.medianDay)
        assertEquals(month.atDay(26), small.estimate(prediction(29), start))
    }

    @Test
    fun rejectsOpenMonth() {
        assertThrows(IllegalArgumentException::class.java) {
            MonthlyCalibration.fit(month, listOf(month.atDay(1)))
        }
    }

    @Test
    fun firstEventShrinkage() {
        assertEquals(month.atDay(20), model.estimate(prediction(29), start))
        assertEquals(month.atDay(4), model.estimate(prediction(1), start))
        assertEquals(month.atDay(9), model.estimate(prediction(10), start))
        assertEquals(month.atDay(10), model.estimate(prediction(10), start.minusSeconds(1)))
    }

    @Test
    fun respectsCutoffAndExclusions() {
        val cutoff = month.atDay(24).atStartOfDay(zone).toInstant()
        assertEquals(month.atDay(24), model.estimate(prediction(26), cutoff))
        assertNull(model.estimate(prediction(23), cutoff))
        assertNull(model.estimate(Prediction.Skipped(Exclusion.OVERDUE), cutoff))
    }
}
