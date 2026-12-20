package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class MonthlyPredictorTest {
    private val cutoff = Instant.parse("2026-12-20T00:00:00Z")
    private val window = ForecastWindow(cutoff, YearMonth.of(2027, 1), ZoneOffset.UTC)

    private fun cycle(month: Int, day: Int = 10, hour: Int = 12): Observation<String> {
        val instant = LocalDateTime.of(2026, month, day, hour, 0).toInstant(ZoneOffset.UTC)
        return Observation("key", month.toString(), instant, instant)
    }

    private val events = (9..11).map { cycle(it) }

    private fun run(
        events: List<Observation<String>>,
        model: MonthlyPredictor = MonthlyPredictor(),
    ) = model.predict("key", events, window)

    private fun expected(events: List<Observation<String>>) = run(events) as Prediction.Expected

    @Test
    fun distinctEstimates() {
        val days = listOf(10, 10, 16)
        assertEquals(12, Estimate.MEAN.estimate(days))
        assertEquals(10, Estimate.MEDIAN.estimate(days))
        assertEquals(13, Estimate.RECENCY.estimate(days))
        assertEquals(11, Estimate.MEDIAN.estimate(listOf(10, 11)))
    }

    @Test
    fun excludesMissingAndIrregular() {
        assertEquals(Prediction.Skipped(Exclusion.INCOMPLETE), run(events.drop(1)))
        assertEquals(Prediction.Skipped(Exclusion.IRREGULAR), run(events.take(2) + cycle(11, 22)))
        assertEquals(
            Prediction.Skipped(Exclusion.OVERDUE),
            MonthlyPredictor().predict("key", events, window, true),
        )
    }

    @Test
    fun revisionsRespectCutoff() {
        val cancelled = events.last().copy(knownAt = cutoff, retracted = true)
        assertEquals(Prediction.Skipped(Exclusion.INCOMPLETE), run(events + cancelled))
        assertEquals(run(events), run(events + cancelled.copy(knownAt = cutoff.plusNanos(1))))
        assertEquals(
            run(events),
            run(events + cycle(11, 1).copy(id = "late", knownAt = cutoff.plusSeconds(5))),
        )
        assertEquals(run(events), run(events + cycle(11, 1).copy(key = "other")))
    }

    @Test
    fun conflictIsOrderIndependent() {
        val conflict = events.last().copy(retracted = true)
        assertEquals(Prediction.Skipped(Exclusion.CONFLICT), run(events + conflict))
        assertEquals(run(events + conflict), run(listOf(conflict) + events))
        val fix = events.last().copy(knownAt = cutoff)
        assertEquals(run(events), run(events + conflict + fix))
        assertEquals(run(events), run(listOf(fix, conflict) + events))
    }

    @Test
    fun firstPaymentPerMonthAndNoDuplicateWeight() {
        val combined = events + cycle(11, 4).copy(id = "earlier") + events
        assertEquals(8, expected(combined.reversed()).date.dayOfMonth)
    }

    @Test
    fun usesLocalCalendarAndLeapDay() {
        val dates =
            listOf("2023-11-30", "2023-12-31", "2024-01-31").map {
                val instant = Instant.parse(it + "T23:30:00Z")
                Observation("key", it, instant, instant)
            }
        val w =
            ForecastWindow(
                Instant.parse("2024-02-01T00:00:00Z"),
                YearMonth.of(2024, 2),
                ZoneOffset.UTC,
            )
        val leap = MonthlyPredictor().predict("key", dates, w) as Prediction.Expected
        assertEquals(LocalDate.of(2024, 2, 29), leap.date)
        val shifted =
            MonthlyPredictor().predict("key", dates, w.copy(zone = ZoneId.of("Asia/Tokyo")))
        assertEquals(Prediction.Skipped(Exclusion.INCOMPLETE), shifted)
    }

    @Test
    fun noVisitBandFromPaymentTime() {
        assertNull(expected(events).band)
        val visits = events.map { it.copy(signal = Signal.VISIT) }
        assertNull(expected(events + visits.take(2)).band)
        assertEquals(VisitBand(12, 16), expected(events + visits).band)
        val mixed =
            listOf(cycle(9, 10, 1), cycle(10, 10, 6), cycle(11, 10, 13)).map {
                it.copy(signal = Signal.VISIT)
            }
        assertNull(expected(events + mixed).band)
    }

    @Test
    fun usesTwelveMonthsForEligibility() {
        val auto = cycle(1).copy(automatic = true)
        assertEquals(Prediction.Skipped(Exclusion.AUTOMATIC), run(events + auto))
        val old = Instant.parse("2025-11-30T23:59:59Z")
        assertEquals(run(events), run(events + auto.copy(occurredAt = old, knownAt = old)))
    }

    @Test
    fun rejectsInvalidEstimatorAndPastDate() {
        assertThrows(IllegalArgumentException::class.java) {
            run(events, MonthlyPredictor(DayEstimator { 0 }))
        }
        assertThrows(IllegalArgumentException::class.java) { MonthlyPredictor(bandHours = 5) }
        assertEquals(
            Prediction.Skipped(Exclusion.PAST),
            MonthlyPredictor().predict("key", events, window.copy(target = window.current)),
        )
    }
}
