package io.github.balus13.cacheoncue.adaptive

import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PairedReplayTest {
    private val group = Segment("s", ZoneOffset.UTC, "regular")
    private val anchor = LocalDateTime.parse("2028-04-15T09:00")
    private val at = anchor.toInstant(ZoneOffset.UTC)
    private val start = Instant.parse("2028-04-01T00:00:00Z")
    private val end = Instant.parse("2028-05-01T00:00:00Z")
    private val raw = anchor.minusMonths(1)
    private val sample =
        TimingSample(
            raw,
            start.minus(Duration.ofDays(31)),
            start,
            raw.toInstant(ZoneOffset.UTC),
            true,
        )
    private val policy = TimingPolicy(10, leads = listOf(Duration.ofMinutes(10)))
    private val replay = PairedReplay<Int>({ "s" })
    private val open = ReplayEvent(1, at, ReplayKind.OPEN)
    private val change = ReplayEvent(1, at.minusSeconds(5), ReplayKind.CHANGE)

    private fun batch(n: Int = 1, visits: Int = 10): List<TimingRequest<Int, String>> {
        val history =
            TimingHistory(
                group,
                (1..10).associate {
                    it.toString() to if (it <= visits) sample else sample.copy(firstVisit = null)
                },
            )
        return (1..n).map { TimingRequest(it, anchor, history) }
    }

    private fun evaluate(
        events: List<ReplayEvent<Int>>,
        push: Boolean = false,
        requests: List<TimingRequest<Int, String>> = batch(),
        p: TimingPolicy = policy,
        closed: Instant = end,
    ) = runBlocking { replay.evaluate(requests, events, p, closed, push) }

    @Test
    fun sparseGroupSeparatesProfilesAndCanFeedGuard() {
        val report = evaluate(listOf(open), requests = batch(visits = 2))
        val trial = requireNotNull(report.trial)
        assertEquals(ProfileOutcome(0, 0, 1), trial.economy)
        assertEquals(ProfileOutcome(1, 0, 1), trial.coverage)
        assertEquals(
            PrefetchProfile.COVERAGE,
            SourceGuard(policy, minVisits = 1).choose(end, trial).profile,
        )
        assertEquals(1, report.economy.foreground)
        assertEquals(1, report.coverage.preparations)
    }

    @Test
    fun staleOpeningIsDistinctFromMiss() {
        val silent = evaluate(listOf(open, change))
        assertEquals(ProfileOutcome(0, 1, 1), silent.coverage.openings)
        val push = evaluate(listOf(change, open), true)
        assertEquals(ProfileOutcome(0, 0, 2), push.coverage.openings)
        assertEquals(1, push.coverage.foreground)
    }

    @Test
    fun laterStaleReadDoesNotPenalizeFirstRead() {
        val result =
            evaluate(
                listOf(
                    open,
                    ReplayEvent(1, at.plusSeconds(1), ReplayKind.CHANGE),
                    ReplayEvent(1, at.plusSeconds(2), ReplayKind.READ),
                )
            )
        assertEquals(1, result.coverage.staleReads)
        assertEquals(2, result.coverage.reads)
        assertEquals(ProfileOutcome(1, 0, 1), result.coverage.openings)
        assertEquals(1, result.trial!!.visits)
    }

    @Test
    fun zeroVisitsStillChargeWastedPreparations() {
        val result = evaluate(emptyList(), requests = batch(3))
        assertNull(result.trial)
        assertEquals(3, result.economy.openings.calls)
        assertEquals(0, result.coverage.reads)
    }

    @Test
    fun chargeBackgroundAndCountOnlyOpeningHits() {
        val result =
            evaluate(
                listOf(open, ReplayEvent(1, at.plusSeconds(1), ReplayKind.READ)),
                p = policy.copy(refreshAfter = Duration.ofMinutes(5)),
            )
        assertEquals(1, result.economy.background)
        assertEquals(ProfileOutcome(1, 0, 2), result.economy.openings)
    }

    @Test
    fun simultaneousChangeThenPreparationThenRead() {
        val result = evaluate(listOf(open, ReplayEvent(1, at.minusSeconds(600), ReplayKind.CHANGE)))
        assertEquals(1, result.economy.openings.fresh)
        assertEquals(
            0,
            evaluate(listOf(open, ReplayEvent(1, at, ReplayKind.CHANGE))).economy.openings.fresh,
        )
    }

    @Test
    fun lateObservationDoesNotExtendEvaluationWindow() {
        val result = evaluate(listOf(open), closed = end.plus(Duration.ofDays(100)))
        assertEquals(end, result.trial!!.closedAt)
        assertEquals(
            GuardReason.INSUFFICIENT,
            SourceGuard(policy, minVisits = 1)
                .choose(end.plus(Duration.ofDays(100)), result.trial)
                .reason,
        )
    }

    @Test
    fun rejectInvalidEventSequences() {
        for (events in
            listOf(
                listOf(open, open),
                listOf(ReplayEvent(1, at, ReplayKind.READ)),
                listOf(ReplayEvent(2, at, ReplayKind.OPEN)),
                listOf(ReplayEvent(1, end, ReplayKind.CHANGE)),
                listOf(ReplayEvent(1, start.minusNanos(1), ReplayKind.OPEN)),
            )) {
            assertThrows(IllegalArgumentException::class.java) { evaluate(events) }
        }
    }

    @Test
    fun rejectFutureHistoryAndUnclosedCycle() {
        val late = TimingHistory(group, mapOf("t" to sample.copy(finalizedAt = start.plusNanos(1))))
        assertThrows(IllegalArgumentException::class.java) {
            evaluate(listOf(open), requests = listOf(TimingRequest(1, anchor, late)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            evaluate(listOf(open), closed = end.minusNanos(1))
        }
    }

    @Test
    fun fixedTraceYieldsIndependentCacheStates() {
        val input = listOf(open, change)
        val a = evaluate(input)
        val b = evaluate(input.reversed())
        assertEquals(a.trial, b.trial)
        assertEquals(a.coverage, b.economy)
    }

    @Test
    fun rejectCrossSourceAndMixedZone() {
        val wrong = TimingHistory(group.copy(partition = "other"), mapOf("t" to sample))
        assertThrows(IllegalArgumentException::class.java) {
            evaluate(listOf(open), requests = listOf(TimingRequest(1, anchor, wrong)))
        }
        val zone = TimingHistory(group.copy(zone = ZoneOffset.ofHours(2)), mapOf("t" to sample))
        assertThrows(IllegalArgumentException::class.java) {
            evaluate(listOf(open), requests = batch() + TimingRequest(2, anchor, zone))
        }
    }

    @Test
    fun tieOrderAndEvictionAreDeterministic() = runBlocking {
        val small = PairedReplay<Int>({ "s" }, 1, 1)
        val reads = listOf(open, ReplayEvent(2, at, ReplayKind.OPEN))
        val a = small.evaluate(batch(2), reads, policy, end, true)
        val b = small.evaluate(batch(2), reads.reversed(), policy, end, true)
        assertEquals(a.trial, b.trial)
        assertEquals(2, a.coverage.foreground)
        assertEquals(4, a.coverage.openings.calls)
    }

    @Test
    fun abandonedAccountIsStillBilledAfterLastRead() {
        val early = ReplayEvent(1, at.minusSeconds(3600), ReplayKind.OPEN)
        val report = evaluate(listOf(early), requests = batch(2))
        assertEquals(2, report.coverage.preparations)
        assertEquals(3, report.coverage.openings.calls)
        assertEquals(1, report.trial!!.visits)
    }
}
