package io.github.balus13.cacheoncue.adaptive

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class TimingTest {
    private val zone = ZoneOffset.UTC
    private val group = Segment("east", zone, "daily")
    private val anchor = LocalDateTime.parse("2027-04-15T12:00")
    private val cutoff = Instant.parse("2027-04-01T00:00:00Z")
    private val planner = PrefetchPlanner<Int, String, String>({ "east" }, { "db" })
    private val policy = TimingPolicy(10)

    private fun month(
        ago: Long = 1,
        shift: Long = 0,
        known: Boolean = true,
        absent: Boolean = false,
        changed: Boolean = false,
    ): List<TimingSample> {
        val raw = anchor.minusMonths(ago)
        val begin = raw.withDayOfMonth(1).toLocalDate().atStartOfDay().toInstant(zone)
        val end = raw.plusMonths(1).withDayOfMonth(1).toLocalDate().atStartOfDay().toInstant(zone)
        val visit = if (absent) null else raw.plusDays(shift).toInstant(zone)
        return List(10) {
            TimingSample(
                raw,
                begin,
                end,
                visit,
                known,
                if (changed) visit!!.minusSeconds(1800) else null,
            )
        }
    }

    private fun requests(
        rows: List<TimingSample>,
        count: Int = 1,
    ): List<TimingRequest<Int, String>> {
        val history = TimingHistory(group, rows.mapIndexed { i, row -> "$i" to row }.toMap())
        return List(count) { TimingRequest(it, anchor, history) }
    }

    private fun decide(rows: List<TimingSample>, p: TimingPolicy = policy) =
        planner.plan(requests(rows), mapOf("db" to p), cutoff).single()

    @Test
    fun changeNearVisitFavorsShortLead() {
        val result = decide(month(changed = true))
        assertEquals(Duration.ofMinutes(10), result.score!!.lead)
        assertEquals(1.0, requireNotNull(result.score).freshProbability, 0.0)
        val early = decide(month(changed = true), policy.copy(leads = listOf(Duration.ofHours(2))))
        assertNull(early.job)
        assertEquals(1.0, early.score!!.changeRisk, 0.0)
    }

    @Test
    fun noVisitsAreNotMissingTelemetry() {
        assertEquals(TimingReason.LOW_VALUE, decide(month(absent = true)).reason)
        assertEquals(TimingReason.PLANNED, decide(emptyList()).reason)
        assertEquals(0.25, decide(month(known = false)).score!!.changeRisk, 0.00001)
    }

    @Test
    fun driftUsesRecentEvidenceAndBoundsCorrection() {
        val r = decide(month(2) + month(shift = 7))
        assertTrue(r.drift)
        assertEquals(Duration.ofDays(5), r.correction)
        assertEquals(10, r.observations)
        assertEquals(Duration.ofDays(-3), decide(month(2) + month(shift = -3)).correction)
    }

    @Test
    fun incompleteOrFutureObservationsCannotEnterPlan() {
        val late = month().map { it.copy(finalizedAt = cutoff.plusSeconds(1)) }
        assertEquals(0, decide(late).observations)
        assertThrows(IllegalArgumentException::class.java) {
            requests(month().map { it.copy(finalizedAt = cutoff.minusSeconds(1)) })
        }
        assertThrows(IllegalArgumentException::class.java) { month(changed = true, known = false) }
    }

    @Test
    fun noBudgetOrNoWindowDoesNotSchedule() {
        assertEquals(TimingReason.SOURCE_BUDGET, decide(month(), policy.copy(budget = 0)).reason)
        assertEquals(
            TimingReason.NO_WINDOW,
            decide(month(), policy.copy(allowedHours = setOf(3))).reason,
        )
        assertEquals(
            TimingReason.NO_WINDOW,
            planner
                .plan(requests(month()), mapOf("db" to policy), anchor.toInstant(zone))
                .single()
                .reason,
        )
    }

    @Test
    fun sharedHourlyLimitTriesSecondBestWindow() {
        val p =
            policy.copy(
                hourlyBudget = 1,
                leads = listOf(Duration.ofMinutes(10), Duration.ofHours(2)),
            )
        val result = planner.plan(requests(month(), 3), mapOf("db" to p), cutoff)
        assertEquals(2, result.mapNotNull { it.job?.due }.distinct().size)
        assertEquals(TimingReason.HOUR_LIMIT, result.last().reason)
    }

    @Test
    fun budgetSharedAcrossCohortsAndRankedByValue() {
        val uncertain = requests(month(known = false)).single()
        val history =
            TimingHistory(
                group.copy(group = "other"),
                month().mapIndexed { i, r -> "$i" to r }.toMap(),
            )
        val certain = TimingRequest(2, anchor, history)
        val result =
            planner.plan(listOf(uncertain, certain), mapOf("db" to policy.copy(budget = 1)), cutoff)
        assertEquals(TimingReason.SOURCE_BUDGET, result.first().reason)
        assertNotNull(result.last().job)
    }

    @Test
    fun rejectDuplicateAndMismatchedKeys() {
        val input = requests(month())
        assertThrows(IllegalArgumentException::class.java) {
            planner.plan(input + input, mapOf("db" to policy), cutoff)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrefetchPlanner<Int, String, String>({ "west" }, { "db" })
                .plan(input, mapOf("db" to policy), cutoff)
        }
    }

    @Test
    fun expiryAndRefreshCostAffectScore() {
        val p = policy.copy(leads = listOf(Duration.ofHours(48)))
        assertNull(decide(month(), p.copy(maxAge = Duration.ofDays(1))).job)
        assertEquals(0.8, decide(month(), p).score!!.value, 0.00001)
        assertEquals(1.0, decide(month(), p.copy(refreshAfter = null)).score!!.value, 0.00001)
    }

    @Test
    fun sourcePoliciesAreIndependent() {
        val local =
            PrefetchPlanner<Int, String, String>({ if (it == 0) "east" else "west" }, { it })
        val first = requests(month()).single()
        val second =
            TimingRequest(1, anchor, TimingHistory(group.copy(partition = "west"), emptyMap()))
        val result =
            local.plan(
                listOf(first, second),
                mapOf("east" to policy.copy(budget = 0), "west" to policy),
                cutoff,
            )
        assertNull(result.first().job)
        assertNotNull(result.last().job)
    }

    @Test
    fun invalidOptionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { policy.copy(leads = emptyList()) }
        assertThrows(IllegalArgumentException::class.java) {
            policy.copy(minimumValue = Double.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) { policy.copy(allowedHours = setOf(24)) }
    }

    @Test
    fun correctionStopsAtStartOfCycle() {
        val r = requests(month(shift = -3)).single()
        val request = TimingRequest(r.key, anchor.withDayOfMonth(1), r.history)
        val plan = planner.plan(listOf(request), mapOf("db" to policy), cutoff).single()
        assertEquals(cutoff, plan.predictedVisit)
        assertEquals(Duration.ofHours(-12), plan.correction)
        assertEquals(TimingReason.NO_WINDOW, plan.reason)
    }

    @Test
    fun localAdmissionUsesActualHourAcrossSpringGap() {
        val history = TimingHistory(group.copy(zone = ZoneId.of("America/New_York")), emptyMap())
        val request = TimingRequest(1, LocalDateTime.parse("2027-03-14T04:00"), history)
        val p =
            TimingPolicy.coverage(1)
                .copy(leads = listOf(Duration.ofHours(2)), allowedHours = setOf(1))
        val plan =
            planner
                .plan(listOf(request), mapOf("db" to p), Instant.parse("2027-03-01T05:00:00Z"))
                .single()
        assertEquals(Instant.parse("2027-03-14T06:00:00Z"), plan.job!!.due)
    }
}
