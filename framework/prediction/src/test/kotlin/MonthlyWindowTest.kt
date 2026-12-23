package io.github.balus13.cacheoncue.prediction

import java.time.*
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class MonthlyWindowTest {
    private val zone = ZoneId.of("America/New_York")

    private fun expected(date: LocalDate) = Prediction.Expected(date, zone, null, 2, 3)

    @Test
    fun boundaries() {
        val first = LocalDate.of(2024, 2, 1)
        val cutoff = first.atStartOfDay(zone).toInstant()
        assertEquals(first.plusDays(3), MonthlyWindow.center(expected(first), cutoff, 3))
        val last = first.withDayOfMonth(29)
        assertEquals(last.minusDays(3), MonthlyWindow.center(expected(last), cutoff, 3))
        assertEquals(first, MonthlyWindow.center(expected(first), cutoff, 0))
        assertNull(MonthlyWindow.center(expected(first.minusDays(1)), cutoff, 3))
        assertNull(MonthlyWindow.center(Prediction.Skipped(Exclusion.IRREGULAR), cutoff, 3))
        assertThrows(IllegalArgumentException::class.java) {
            MonthlyWindow.center(expected(first), cutoff, -1)
        }
    }

    @Test
    fun extremeCalendarAndLocalCutoff() {
        val date = LocalDate.MAX
        val forecast = Prediction.Expected(date, ZoneOffset.UTC, null, 0, 3)
        assertEquals(
            date,
            MonthlyWindow.center(forecast, date.atStartOfDay(ZoneOffset.UTC).toInstant(), 31),
        )
        val local = LocalDate.of(2024, 3, 28)
        val cutoff = Instant.parse("2024-03-29T02:00:00Z")
        assertEquals(local, MonthlyWindow.center(expected(local), cutoff, 3))
    }

    @Test
    fun neverLosesAnInMonthHit() {
        for (start in listOf("2023-02", "2024-02", "2024-03", "2024-04")) {
            val month = YearMonth.parse(start)
            for (day in 1..month.lengthOfMonth()) {
                val first = month.atDay(day)
                val cutoff = first.atStartOfDay(zone).toInstant()
                for (p in day..month.lengthOfMonth()) {
                    val forecast = expected(month.atDay(p))
                    for (radius in 0..31) {
                        val center = checkNotNull(MonthlyWindow.center(forecast, cutoff, radius))
                        assertTrue(center in first..month.atEndOfMonth())
                        for (actual in day..month.lengthOfMonth()) {
                            if (abs(actual - p) <= radius) {
                                val distance = ChronoUnit.DAYS.between(center, month.atDay(actual))
                                assertTrue(abs(distance) <= radius)
                            }
                        }
                    }
                }
            }
        }
    }
}
