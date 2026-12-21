package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import java.time.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TrafficGuardTest {
    private val start = Instant.parse("2028-05-01T00:00:00Z")
    private val hour = start.plusSeconds(3600)
    private val end = hour.plusSeconds(3600)
    private val active = PrefetchProfile.COVERAGE
    private val demand = PrefetchProfile.DEMAND

    private fun job(i: Int) = Preparation(i, Tier.HOT, start, end)

    @Test
    fun noOverbookingAcrossConcurrentBatches() = runBlocking {
        val gate = DispatchBudget<Int>("a", start, end, 50, 30) { "a" }
        val attempts =
            List(1000) { async(Dispatchers.Default) { gate.claim(job(it % 80), start, active) } }
                .awaitAll()
        assertEquals(30, attempts.count { it == Admission.ACCEPTED })
        assertEquals(30, gate.peakHour())
        assertEquals(
            20,
            (100..150).count { gate.claim(job(it), hour, active) == Admission.ACCEPTED },
        )
        assertEquals(50, gate.used())
        assertEquals(Admission.CYCLE_LIMIT, gate.claim(job(200), hour, active))
    }

    @Test
    fun exactBoundariesAndRetry() {
        val gate = DispatchBudget<Int>("a", start, end, 2, 1) { if (it < 0) "b" else "a" }
        assertThrows(IllegalArgumentException::class.java) { gate.claim(job(-1), start, active) }
        assertEquals(Admission.DISABLED, gate.claim(job(0), start, demand))
        assertEquals(Admission.OUTSIDE_WINDOW, gate.claim(job(0), end, active))
        assertEquals(
            Admission.OUTSIDE_WINDOW,
            gate.claim(job(0).copy(deadline = hour), hour, active),
        )
        assertEquals(Admission.OUTSIDE_WINDOW, gate.claim(job(0).copy(due = hour), start, active))
        assertEquals(Admission.ACCEPTED, gate.claim(job(0), start, active))
        assertEquals(Admission.HOUR_LIMIT, gate.claim(job(1), hour.minusNanos(1), active))
        assertEquals(Admission.DUPLICATE, gate.claim(job(0), hour, active))
        assertEquals(Admission.ACCEPTED, gate.claim(job(1), hour, active))
    }

    @Test
    fun compareCallsBeforeApplyingHysteresis() {
        val guard = SourceGuard(TimingPolicy(100))
        val trial =
            TrialPair("a", start, 100, ProfileOutcome(65, 0, 101), ProfileOutcome(95, 0, 111))
        assertEquals(demand, guard.chooseWithinTraffic(start, trial, 100).profile)
        assertEquals(
            PrefetchProfile.ECONOMY,
            guard.chooseWithinTraffic(start, trial, 100, 1000, active).profile,
        )
        assertEquals(active, guard.chooseWithinTraffic(start, trial, 100, 1100).profile)
        assertEquals(demand, guard.chooseWithinTraffic(start, trial, null).profile)
        assertEquals(
            demand,
            guard.chooseWithinTraffic(start, trial, Int.MAX_VALUE, online = false).profile,
        )
        assertEquals(active, guard.chooseWithinTraffic(start, trial, Int.MAX_VALUE, 10000).profile)
        assertThrows(IllegalArgumentException::class.java) {
            guard.chooseWithinTraffic(start, trial, 100, -1)
        }
    }

    @Test
    fun missedVisitsAndDriftChargeUnusedWork() = runBlocking {
        val anchor = LocalDateTime.of(2028, 5, 15, 10, 0)
        val previous = anchor.minusMonths(1)
        val sample =
            TimingSample(
                previous,
                start.minusSeconds(30L * 86400),
                start,
                previous.toInstant(ZoneOffset.UTC),
                true,
            )
        val history =
            TimingHistory(
                Segment("a", ZoneOffset.UTC, "regular"),
                List(30) { it.toString() to sample }.toMap(),
            )
        val batch = List(200) { TimingRequest(it, anchor, history) }
        val policy = TimingPolicy(200, hourlyBudget = 20, refreshAfter = null)
        val report =
            PairedReplay<Int>({ "a" })
                .evaluate(
                    batch,
                    List(100) {
                        ReplayEvent(
                            it,
                            anchor.minusDays(4).toInstant(ZoneOffset.UTC),
                            ReplayKind.OPEN,
                        )
                    },
                    policy,
                    start.plusSeconds(31L * 86400),
                    true,
                )
        val trial = checkNotNull(report.trial)
        assertEquals(100, trial.visits)
        for (counts in listOf(report.economy, report.coverage)) {
            assertTrue(counts.preparations > 0)
            assertEquals(100 + counts.preparations, counts.openings.calls)
            assertEquals(0, counts.openings.fresh)
        }
        assertEquals(
            demand,
            SourceGuard(policy, freshFloor = 0.0)
                .chooseWithinTraffic(trial.closedAt, trial, 100)
                .profile,
        )
    }
}
