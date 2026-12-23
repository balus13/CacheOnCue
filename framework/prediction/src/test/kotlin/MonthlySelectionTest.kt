package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class MonthlySelectionTest {
    private val month = YearMonth.of(2024, 2)
    private val zone = ZoneId.of("America/New_York")
    private val start = month.atDay(1).atStartOfDay(zone).toInstant()

    private fun date(d: Int) = month.minusMonths(1).atDay(d)

    private fun expected(d: Int) = Prediction.Expected(month.atDay(d), zone, null, 2, 3)

    private val baseline = MonthlyCalibration.fit(month, List(100) { date(8) })

    private fun model(rows: List<MonthlyReturn>) = MonthlySelection.fit(month, zone, baseline, rows)

    private fun row(c: Int, a: Int, logged: Int? = null) =
        MonthlyReturn(date(c), date(a), start, logged?.let(::date))

    @Test
    fun sparseAndLateData() {
        val stale = date(5).minusMonths(3)
        val rows =
            List(29) { row(20, 5, 6) } +
                listOf(
                    row(20, 5, 6).copy(knownAt = start.plusNanos(1)),
                    MonthlyReturn(stale, stale, start),
                    MonthlyReturn(month.atDay(1), month.atDay(1), start),
                )
        val fit = model(rows)
        assertEquals(29, fit.sampleSize)
        val result = checkNotNull(fit.estimate(expected(20), start))
        assertEquals(month.atDay(16), result.date)
        assertNull(result.range)
        assertNull(fit.estimate(Prediction.Skipped(Exclusion.OVERDUE), start))
    }

    @Test
    fun adaptsToChangesAndUsesLoggedErrorsOnly() {
        val fit = model(List(30) { row(22, 6) })
        assertEquals(MonthlyRule.MEDIAN, fit.rule)
        assertEquals(month.atDay(6), fit.estimate(expected(22), start)?.date)
        assertEquals(0, fit.errorCount)
        assertNull(fit.estimate(expected(22), start)?.range)
        assertEquals(MonthlyRule.CENTER, model(List(30) { row(22, 22) }).rule)
    }

    @Test
    fun rangeUsesFiniteSampleRankAndCalendarLimits() {
        val fit = model(List(24) { row(26, 26, 25) } + List(6) { row(26, 26, 19) })
        val range = checkNotNull(fit.estimate(expected(29), start)?.range)
        assertEquals(month.atDay(19), range.start)
        assertEquals(month.atDay(29), range.endInclusive)
        val cutoff = month.atDay(25).atStartOfDay(zone).toInstant()
        assertNull(fit.estimate(expected(24), cutoff))
        assertEquals(month.atDay(25), fit.estimate(expected(26), cutoff)?.range?.start)
    }

    @Test
    fun avoidsAnUnseenWeekdayWithEnoughHistory() {
        // January 8 is Monday. February 6 is Tuesday.
        val rows = List(100) { row(8, 8) }
        assertEquals(month.atDay(5), model(rows).estimate(expected(6), start)?.date)
        assertEquals(month.atDay(6), model(rows.drop(1)).estimate(expected(6), start)?.date)
        val cutoff = month.atDay(6).atStartOfDay(zone).toInstant()
        // The three-day window cannot start before the sixth, so its center is the ninth.
        assertEquals(month.atDay(9), model(rows).estimate(expected(6), cutoff)?.date)
    }

    @Test
    fun rejectsLowerErrorAtTheExpenseOfWindowHits() {
        // Moving every forecast to day five reduces total error but loses ten window hits.
        val rows = List(10) { row(26, 20) } + List(6) { row(5, 5) } + List(14) { row(26, 1) }
        val fit = model(rows)
        assertEquals(MonthlyRule.CALIBRATED, fit.rule)
        assertEquals(month.atDay(20), fit.estimate(expected(26), start)?.date)
    }

    @Test
    fun rejectsLookaheadAndMixedCalendars() {
        val fit = model(emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            fit.estimate(expected(8), start.minusNanos(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            fit.estimate(expected(8).copy(zone = ZoneOffset.UTC), start)
        }
        assertThrows(IllegalArgumentException::class.java) {
            model(listOf(row(7, 8).copy(knownAt = Instant.EPOCH)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            row(8, 9).copy(issued = month.atDay(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MonthlySelection.fit(month.minusMonths(1), zone, baseline, emptyList())
        }
    }
}
