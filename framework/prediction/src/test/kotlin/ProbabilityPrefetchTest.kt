package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class ProbabilityPrefetchTest {
    private val month = YearMonth.of(2024, 2)
    private val zone = ZoneId.of("America/New_York")
    private val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()

    private fun row(day: Int, actual: Int?, age: Long = 1): PrefetchOutcome {
        val period = month.minusMonths(age)
        return PrefetchOutcome(period.atDay(day), actual?.let(period::atDay), cutoff)
    }

    private fun model(
        rows: List<PrefetchOutcome> = emptyList(),
        benefit: Double = 2.0,
        cost: Double = 1.0,
        radius: Int = 3,
    ) = ProbabilityPrefetch.fit(month, zone, rows, benefit, cost, radius)

    private fun estimate(day: Int?, p: Double?) = PersonalEstimate(day?.let(month::atDay), p, null)

    @Test
    fun respectsBreakEvenAndSkipsMissingInputs() {
        val result =
            model()
                .plan(
                    listOf(
                        1 to estimate(null, 1.0),
                        2 to estimate(1, null),
                        3 to estimate(8, 2.0 / 3.0),
                        4 to estimate(11, 1.0),
                    ),
                    4,
                )
        assertEquals(
            listOf(
                PrefetchReason.NO_DATE,
                PrefetchReason.NO_PROBABILITY,
                PrefetchReason.LOW_VALUE,
                PrefetchReason.SELECTED,
            ),
            result.map { it.reason },
        )
        assertTrue(result.take(3).all { it.start == null && it.endInclusive == null })
        assertEquals(2.0 / 3.0, checkNotNull(result.last().returnThreshold), 1e-10)
        assertEquals(
            PrefetchReason.LOW_VALUE,
            model(benefit = 1.0).plan(listOf(1 to estimate(5, 1.0)), 1).single().reason,
        )
    }

    @Test
    fun ranksByUsefulProbabilityAndPreservesOrder() {
        val rows = List(50) { row(4, 7) } + List(50) { row(20, 10) }
        val result =
            model(rows)
                .plan(
                    listOf(
                        "late" to estimate(20, 1.0),
                        "early" to estimate(4, 0.7),
                        "tie" to estimate(5, 0.7),
                    ),
                    1,
                )
        assertEquals(listOf("late", "early", "tie"), result.map { it.key })
        assertEquals(
            listOf(PrefetchReason.LOW_VALUE, PrefetchReason.SELECTED, PrefetchReason.BUDGET),
            result.map { it.reason },
        )
        assertTrue(checkNotNull(result.first().returnThreshold) > 1.0)
        assertEquals(
            PrefetchReason.BUDGET,
            model().plan(listOf(0 to estimate(5, 1.0)), 0).single().reason,
        )
    }

    @Test
    fun usesOnlyClosedHistoryWithoutCountingNonReturnsTwice() {
        val excluded =
            listOf(
                row(4, 4, 4),
                row(4, 4, 0),
                row(4, 4).copy(knownAt = cutoff.plusNanos(1)),
                row(4, null),
            )
        val input = listOf(1 to estimate(3, 0.9))
        assertEquals(
            model().plan(input, 1).single().usefulProbability,
            model(excluded).plan(input, 1).single().usefulProbability,
        )
        assertTrue(
            checkNotNull(model(listOf(row(4, 4, 3))).plan(input, 1).single().usefulProbability) >
                0.45
        )
        assertThrows(IllegalArgumentException::class.java) {
            model(listOf(row(6, 4).copy(knownAt = cutoff.minusNanos(1))))
        }
    }

    @Test
    fun clipsWindowsToLocalMonth() {
        val result = model().plan(listOf(1 to estimate(1, 1.0), 2 to estimate(29, 1.0)), 2)
        assertEquals(month.atDay(1), result.first().start)
        assertEquals(month.atDay(4), result.first().endInclusive)
        assertEquals(month.atDay(26), result.last().start)
        assertEquals(month.atDay(29), result.last().endInclusive)
    }

    @Test
    fun calibratesWithBothReturnsAndNonReturns() {
        val rows =
            List(40) { row(4, 4).copy(activeMonths = 12) } +
                List(40) { row(4, null).copy(activeMonths = 3) }
        val input = listOf("active" to estimate(4, 0.6), "other" to estimate(4, 0.9))
        val result = model(rows).plan(input, 2, mapOf("active" to 12, "other" to 3))
        assertEquals(52.0 / 60, checkNotNull(result[0].calibratedReturn), 1e-10)
        assertEquals(0.3, checkNotNull(result[1].calibratedReturn), 1e-10)
        assertEquals(PrefetchReason.SELECTED, result[0].reason)
        assertEquals(PrefetchReason.LOW_VALUE, result[1].reason)
        assertThrows(IllegalArgumentException::class.java) {
            model().plan(input, 1, mapOf("active" to 13))
        }
        assertThrows(IllegalArgumentException::class.java) { row(1, 1).copy(activeMonths = 0) }
    }

    @Test
    fun limitsEveryRoundAndNeverSchedulesAbstentions() {
        val fit = model()
        val input = (0..100).map { it to estimate(if (it % 7 == 0) null else 10, it / 100.0) }
        for (cap in listOf(0, 1, 5, 10, 100)) {
            val result = fit.plan(input, cap)
            val selected = result.filter { it.reason == PrefetchReason.SELECTED }
            assertEquals(
                (100 downTo 67).filter { it % 7 != 0 }.take(cap).toSet(),
                selected.map { it.key }.toSet(),
            )
            assertTrue(result.all { (it.start != null) == (it.reason == PrefetchReason.SELECTED) })
        }
    }

    @Test
    fun rejectsBadInputs() {
        for (p in listOf(Double.NaN, Double.POSITIVE_INFINITY, -0.1, 1.1)) {
            assertThrows(IllegalArgumentException::class.java) {
                model().plan(listOf(1 to estimate(3, p)), 1)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { model(benefit = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { model(cost = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { model(radius = 31) }
        assertThrows(IllegalArgumentException::class.java) {
            model().plan(List(2) { 1 to estimate(1, 1.0) }, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            model()
                .plan(listOf(1 to estimate(1, 1.0).copy(date = month.minusMonths(1).atDay(1))), 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            model().plan(emptyList<Pair<Int, PersonalEstimate>>(), -1)
        }
    }

    @Test
    fun cautiousModeDiscountsSparseEvidenceAndIgnoresFutureOutcomes() {
        val candidates = listOf("sku" to estimate(3, 0.8))
        fun cautious(rows: List<PrefetchOutcome>) =
            ProbabilityPrefetch.fitCautious(month, zone, rows, 2.0, 1.0)
                .plan(candidates, 1)
                .single()

        val original = model().plan(candidates, 1).single()
        val sparse = cautious(emptyList())
        assertEquals(PrefetchReason.SELECTED, original.reason)
        assertEquals(PrefetchReason.LOW_VALUE, sparse.reason)
        assertTrue(
            checkNotNull(sparse.usefulProbability) < checkNotNull(original.usefulProbability)
        )
        val late = List(100) { row(3, 3).copy(knownAt = cutoff.plusSeconds(1)) }
        assertEquals(sparse.usefulProbability, cautious(late).usefulProbability)
        assertEquals(PrefetchReason.SELECTED, cautious(List(100) { row(3, 3) }).reason)
    }

    @Test
    fun dayRankingChangesOnlyOrderAmongEligibleKeys() {
        val rows = List(40) { row(10, 25) } + List(40) { row(15, 15) }
        val policy = model(rows)
        val inputs =
            listOf(
                "a" to estimate(10, 0.99),
                "b" to estimate(15, 0.95),
                "c" to estimate(15, 0.5),
                "d" to estimate(null, null),
            )
        val original = policy.plan(inputs, 1)
        val ranked = policy.planByDay(inputs, 1)
        assertEquals("a", original.single { it.reason == PrefetchReason.SELECTED }.key)
        assertEquals("b", ranked.single { it.reason == PrefetchReason.SELECTED }.key)
        assertEquals(original.map { it.usefulProbability }, ranked.map { it.usefulProbability })
        assertEquals(PrefetchReason.LOW_VALUE, ranked[2].reason)
        assertEquals(PrefetchReason.NO_DATE, ranked[3].reason)
        assertNull(ranked[0].start)
        assertEquals(month.atDay(12), ranked[1].start)
        assertEquals(month.atDay(18), ranked[1].endInclusive)
        assertTrue(policy.planByDay(inputs, 0).none { it.reason == PrefetchReason.SELECTED })
    }

    @Test
    fun dayWeightsIgnoreUnclosedAndExpiredObservations() {
        val rows =
            listOf(
                row(10, 25, 4),
                row(10, 25).copy(knownAt = cutoff.plusSeconds(1)),
                row(10, 25, 0),
            )
        val inputs = listOf("a" to estimate(10, 0.99), "b" to estimate(15, 0.99))
        assertEquals(PrefetchReason.SELECTED, model(rows).planByDay(inputs, 1).first().reason)
        assertEquals(
            model().plan(inputs, 1).map { it.reason },
            model(rows).planByDay(inputs, 1).map { it.reason },
        )
    }

    @Test
    fun personalWindowsReorderWithoutCreatingNewAdmissions() {
        val candidates =
            listOf("a" to estimate(12, .99), "b" to estimate(12, .95), "c" to estimate(12, .5))
        val dates = mapOf("a" to List(6) { 21 }, "b" to List(6) { 9 }, "c" to List(6) { 12 })
        val old = model().planByDay(candidates, 1, dates.mapValues { 6 })
        val result = model().planByHistory(candidates, 1, dates)
        assertEquals(PrefetchReason.SELECTED, old[0].reason)
        assertEquals(PrefetchReason.BUDGET, result[0].reason)
        assertEquals(PrefetchReason.SELECTED, result[1].reason)
        assertEquals(PrefetchReason.LOW_VALUE, result[2].reason)
        assertEquals(old.map { it.usefulProbability }, result.map { it.usefulProbability })
        assertEquals(month.atDay(9), result[1].start)
        assertEquals(month.atDay(15), result[1].endInclusive)
        assertTrue(model().planByHistory(candidates, 0, dates).none { it.start != null })
    }

    @Test
    fun personalRankingUsesOnlyTheLastTwelveClosedMonthsAndCountsAbsence() {
        val candidates = listOf("a" to estimate(12, 1.0), "b" to estimate(12, 1.0))
        val recent = listOf(12, 12, 12)
        val input = mapOf("a" to List(9) { 0 } + recent, "b" to recent)
        val result = model().planByHistory(candidates, 1, input)
        assertEquals(PrefetchReason.SELECTED, result[1].reason)
        val tied = mapOf("a" to List(12) { 25 } + List(12) { 12 }, "b" to List(12) { 12 })
        assertEquals(PrefetchReason.SELECTED, model().planByHistory(candidates, 1, tied)[0].reason)
    }

    @Test
    fun personalRankingRequiresValidHistoryForEveryDatedCandidate() {
        val inputs = listOf("a" to estimate(12, 1.0))
        for (days in listOf(emptyList(), listOf(0), listOf(32), listOf(31, 1, 1), List(25) { 1 })) {
            assertThrows(IllegalArgumentException::class.java) {
                model().planByHistory(inputs, 1, mapOf("a" to days))
            }
        }
        assertThrows(NoSuchElementException::class.java) {
            model().planByHistory(inputs, 1, emptyMap())
        }
        val missing = listOf("a" to estimate(null, null))
        assertEquals(
            PrefetchReason.NO_DATE,
            model().planByHistory(missing, 1, emptyMap()).single().reason,
        )
    }

    @Test
    fun recentReversalBreaksHistoryTieWithoutAdmittingIneligibleKeys() {
        val keys =
            listOf("a" to estimate(12, 1.0), "b" to estimate(12, 1.0), "c" to estimate(12, .01))
        val days =
            mapOf(
                "a" to listOf(12, 12, 12, 22, 22, 22),
                "b" to listOf(22, 22, 22, 12, 12, 12),
                "c" to List(6) { 12 },
            )
        val base = model().planByHistory(keys, 1, days)
        val ranked = model().planByRecentHistory(keys, 1, days)
        assertEquals(PrefetchReason.SELECTED, base.first().reason)
        assertEquals(PrefetchReason.SELECTED, ranked[1].reason)
        assertEquals(PrefetchReason.LOW_VALUE, ranked[2].reason)
        assertEquals(base.map { it.usefulProbability }, ranked.map { it.usefulProbability })
    }

    @Test
    fun shortHistoryFallsBackToCalendarOrdering() {
        val keys = listOf(1 to estimate(12, .99), 2 to estimate(12, .95))
        val days = mapOf(1 to listOf(22, 22), 2 to listOf(12, 12))
        assertEquals(
            PrefetchReason.SELECTED,
            model().planByRecentHistory(keys, 1, days).first().reason,
        )
    }

    @Test
    fun radiusAdviceIsBoundedAndRequiresSixObservedReturns() {
        val date = month.atDay(12)
        assertEquals(1, model().suggestedRadius(date, List(6) { 12 }))
        assertEquals(2, model().suggestedRadius(date, List(6) { 11 }))
        assertEquals(3, model().suggestedRadius(date, List(5) { 12 }))
        assertEquals(3, model().suggestedRadius(date, listOf(0, 12, 12, 12, 12, 12)))
        assertEquals(0, model(radius = 0).suggestedRadius(date, List(6) { 12 }))
        assertThrows(IllegalArgumentException::class.java) {
            model().suggestedRadius(date, listOf(32))
        }
    }

    @Test
    fun timingUsesOnlyClosedNearbyForecastsAndPreservesClippedEdges() {
        val rows = List(20) { row(10, 15) }
        assertEquals(month.atDay(12), model(rows).suggestedCenter(month.atDay(10)))
        assertEquals(month.atDay(10), model(rows.drop(1)).suggestedCenter(month.atDay(10)))
        assertEquals(month.atDay(8), model(rows).suggestedCenter(month.atDay(8)))
        assertEquals(month.atDay(2), model(List(20) { row(2, 7) }).suggestedCenter(month.atDay(2)))
        assertEquals(
            month.atDay(28),
            model(List(20) { row(28, 24) }).suggestedCenter(month.atDay(28)),
        )
        assertEquals(month.atDay(10), model(rows, radius = 0).suggestedCenter(month.atDay(10)))
        assertThrows(IllegalArgumentException::class.java) {
            model(rows).suggestedCenter(month.plusMonths(1).atDay(10))
        }
    }

    @Test
    fun timingIgnoresLateExpiredFutureAndNullOutcomes() {
        val day = month.atDay(10)
        val valid = List(19) { row(10, 15) }
        val excluded =
            listOf(
                row(10, 15, 4),
                row(10, 15, 0),
                row(10, null),
                row(10, 15).copy(knownAt = cutoff.plusSeconds(1)),
            )
        assertEquals(day, model(valid + excluded).suggestedCenter(day))
        assertEquals(month.atDay(12), model(valid + row(11, 15)).suggestedCenter(day))
    }

    @Test
    fun timingRequiresAbsoluteAndRelativeGain() {
        val day = month.atDay(10)
        val neutral = row(10, 10)
        assertEquals(day, model(List(19) { neutral } + row(10, 15)).suggestedCenter(day))
        assertEquals(
            day,
            model(List(39) { neutral } + List(2) { row(10, 15) }).suggestedCenter(day),
        )
        assertEquals(
            month.atDay(12),
            model(List(38) { neutral } + List(2) { row(10, 15) }).suggestedCenter(day),
        )
    }
}
