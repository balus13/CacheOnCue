package io.github.balus13.cacheoncue.adaptive

import java.sql.SQLException
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class GuardedTest {
    private val now = Instant.parse("2028-04-01T00:00:00Z")
    private val anchor = LocalDateTime.parse("2028-04-15T12:00")
    private val segment = Segment("s", ZoneOffset.UTC, "g")
    private val request = GuardedRequest(1, anchor, segment)
    private val guard = SourceGuard(TimingPolicy(1))
    private val trial =
        TrialPair("s", now, 100, ProfileOutcome(60, 1, 120), ProfileOutcome(80, 0, 200))

    private fun history(g: Segment<String>): TimingHistory<String> {
        val raw = anchor.minusMonths(1)
        val sample =
            TimingSample(
                raw,
                raw.minusDays(2).toInstant(ZoneOffset.UTC),
                now,
                raw.toInstant(ZoneOffset.UTC),
                true,
            )
        return TimingHistory(g, (1..10).associate { it.toString() to sample })
    }

    private fun planner(reader: HistoryReader) = GuardedPlanner<Int>(reader) { "s" }

    @Test
    fun chargeForAdditionalCalls() {
        assertEquals(PrefetchProfile.COVERAGE, guard.choose(now, trial).profile)
        assertEquals(PrefetchProfile.ECONOMY, guard.copy(callCost = 0.5).choose(now, trial).profile)
    }

    @Test
    fun enforceHardFloorsBeforeHysteresis() {
        val g = guard.copy(switchMargin = 1.0)
        assertEquals(GuardReason.RETAINED, g.choose(now, trial, PrefetchProfile.ECONOMY).reason)
        assertEquals(
            PrefetchProfile.COVERAGE,
            g.copy(freshFloor = 0.61).choose(now, trial, PrefetchProfile.ECONOMY).profile,
        )
        assertEquals(
            PrefetchProfile.ECONOMY,
            g.copy(callsPerVisit = 1.5).choose(now, trial, PrefetchProfile.COVERAGE).profile,
        )
        assertEquals(
            GuardReason.QUALITY,
            g.copy(staleCeiling = 0.0, callsPerVisit = 1.5).choose(now, trial).reason,
        )
    }

    @Test
    fun requireRecentAndSufficientEvidence() {
        for (t in
            listOf(
                null,
                trial.copy(closedAt = now.plusNanos(1)),
                trial.copy(closedAt = now.minusSeconds(36 * 86400L)),
                trial.copy(visits = 99),
            )) {
            assertEquals(GuardReason.INSUFFICIENT, guard.choose(now, t).reason)
        }
        assertEquals(
            PrefetchProfile.COVERAGE,
            guard.choose(now.plus(Duration.ofDays(35)), trial).profile,
        )
    }

    @Test
    fun invalidInputs() {
        assertThrows(IllegalArgumentException::class.java) { guard.copy(callCost = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { guard.copy(freshFloor = 1.1) }
        assertThrows(IllegalArgumentException::class.java) { trial.copy(visits = 1) }
        assertThrows(IllegalArgumentException::class.java) { ProfileOutcome(-1, 0, 1) }
    }

    @Test
    fun degradedSourceDoesNotReadHistory() {
        val p = planner { _, _, _, _ -> error("unexpected read") }
        assertTrue(p.plan(listOf(request), guard, now, trial, online = false).jobs.isEmpty())
        assertTrue(p.plan(listOf(request), guard, now, null).jobs.isEmpty())
    }

    @Test
    fun oneSnapshotPerCohortAndBudgetAcrossAll() {
        var calls = 0
        val p = planner { g, _, _, _ ->
            calls++
            history(g)
        }
        val result =
            p.plan(
                listOf(
                    request,
                    request.copy(key = 2),
                    request.copy(key = 3, segment = segment.copy(group = "b")),
                ),
                guard,
                now,
                trial,
            )
        assertEquals(2, calls)
        assertEquals(1, result.jobs.size)
        assertEquals(2, result.plans.count { it.reason == TimingReason.SOURCE_BUDGET })
        assertTrue(
            p.plan(
                    listOf(request),
                    guard.copy(policy = TimingPolicy(1, hourlyBudget = 0)),
                    now,
                    trial,
                )
                .jobs
                .isEmpty()
        )
    }

    @Test
    fun noPartialBatchOnSqlFailureAndNextCallRecovers() {
        var failed = true
        val p = planner { g, _, _, _ ->
            if (g.group == "b" && failed) throw SQLException() else history(g)
        }
        val batch = listOf(request, request.copy(key = 2, segment = segment.copy(group = "b")))
        val result = p.plan(batch, guard, now, trial)
        assertEquals(GuardReason.HISTORY_FAILURE, result.selection.reason)
        assertTrue(result.jobs.isEmpty())
        failed = false
        assertEquals(1, p.plan(batch, guard, now, trial).jobs.size)
    }

    @Test
    fun missingOrOldHistory() {
        val p = planner { _, _, _, _ -> null }
        assertEquals(
            GuardReason.MISSING_HISTORY,
            p.plan(listOf(request), guard, now, trial).selection.reason,
        )
        val old = planner { g, _, _, _ -> history(g) }
        assertTrue(
            old.plan(listOf(request.copy(anchor = anchor.plusMonths(6))), guard, now, trial)
                .jobs
                .isEmpty()
        )
    }

    @Test
    fun rejectAmbiguousInputAndWrongRoute() {
        val p = planner { g, _, _, _ -> history(g) }
        for (b in
            listOf(
                emptyList(),
                listOf(request, request),
                listOf(request.copy(segment = segment.copy(partition = "x"))),
                listOf(request, request.copy(key = 2, anchor = anchor.plusMonths(1))),
            )) {
            assertThrows(IllegalArgumentException::class.java) { p.plan(b, guard, now, trial) }
        }
    }

    @Test
    fun neverSwallowCancellation() {
        val p = planner { _, _, _, _ -> throw java.util.concurrent.CancellationException() }
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            p.plan(listOf(request), guard, now, trial)
        }
    }

    @Test
    fun changeInsideShortestLeadDoesNotScheduleWork() {
        val raw = anchor.minusMonths(1)
        val visit = raw.toInstant(ZoneOffset.UTC)
        val row =
            TimingSample(raw, visit.minusSeconds(86400), now, visit, true, visit.minusSeconds(300))
        val p = planner { g, _, _, _ ->
            TimingHistory(g, (1..10).associate { it.toString() to row })
        }
        val result = p.plan(listOf(request), guard, now, trial)
        assertEquals(TimingReason.LOW_VALUE, result.plans.single().reason)
        assertTrue(result.jobs.isEmpty())
    }

    @Test
    fun requireEvidenceFromSameSource() {
        val p = planner { g, _, _, _ -> history(g) }
        assertThrows(IllegalArgumentException::class.java) {
            p.plan(listOf(request), guard, now, trial.copy(source = "other"))
        }
    }
}
