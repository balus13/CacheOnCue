package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import java.sql.SQLException
import java.time.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AutomaticTest {
    private val start = Instant.parse("2028-04-01T00:00:00Z")
    private val end = Instant.parse("2028-05-01T00:00:00Z")
    private val zone = ZoneOffset.UTC
    private val group = Segment("s", zone, "g")
    private val clock =
        object : Clock() {
            @Volatile var value = start

            override fun instant() = value

            override fun getZone(): ZoneId = ZoneOffset.UTC

            override fun withZone(zone: ZoneId): Clock = fixed(value, zone)
        }
    private val guard = SourceGuard(TimingPolicy(10), minVisits = 1)
    private val journal = AccessJournal<Int>("s", zone, clock)
    private val store =
        object : ProfileStore {
            @Volatile var state: ProfileState? = null
            @Volatile var down = false

            override fun latest(source: String, zone: ZoneId): ProfileState? {
                if (down) throw SQLException()
                return state
            }

            @Synchronized
            override fun advance(state: ProfileState): Boolean {
                if (this.state?.let { it.cycle >= state.cycle } == true) return false
                this.state = state
                return true
            }
        }

    private fun inputs(month: YearMonth): List<TimingRequest<Int, String>> {
        val anchor = month.atDay(12).atTime(9, 0)
        val raw = anchor.minusMonths(1)
        val sample =
            TimingSample(
                raw,
                raw.minusDays(1).toInstant(zone),
                month.atDay(1).atStartOfDay().toInstant(zone),
                raw.toInstant(zone),
                true,
            )
        val rows =
            (1..10).associate {
                it.toString() to if (it <= 2) sample else sample.copy(firstVisit = null)
            }
        return listOf(TimingRequest(1, anchor, TimingHistory(group, rows)))
    }

    private fun planner(
        j: AccessJournal<Int> = journal,
        complete: Boolean = true,
        push: Boolean = false,
        observer: DecisionObserver = DecisionObserver { _, _, _ -> },
        online: Boolean = true,
    ) =
        AutomaticPlanner(
            j,
            store,
            guard,
            { "s" },
            ::inputs,
            { complete },
            push,
            observer = observer,
            online = { online },
        )

    private suspend fun populate(
        j: AccessJournal<Int> = journal,
        change: Boolean = false,
        key: Int = 1,
    ) {
        j.observe(CacheOnCue.create<Int, Int> { source(CacheDataSource { 42 }) }).use {
            clock.value = Instant.parse("2028-04-12T09:00:00Z")
            assertEquals(42, it.get(key))
            if (change) {
                clock.value = clock.value.plusSeconds(30)
                j.changed(key)
            }
            clock.value = clock.value.plusSeconds(60)
            assertEquals(42, it.read(key).value)
        }
        clock.value = end
    }

    @Test
    fun scheduleFromPersistedChoice() = runBlocking {
        populate()
        assertEquals(PrefetchProfile.COVERAGE, planner().evaluate().profile)
        assertEquals(1, planner().jobs(inputs(YearMonth.of(2028, 5))).size)
        assertTrue(planner(online = false).jobs(inputs(YearMonth.of(2028, 5))).isEmpty())
        clock.value = Instant.parse("2028-06-01T00:00:00Z")
        assertTrue(planner().jobs(inputs(YearMonth.of(2028, 6))).isEmpty())
    }

    @Test
    fun staleRepeatsRollbackEvenWhenOpenIsFresh() = runBlocking {
        store.state =
            ProfileState(
                "s",
                zone,
                YearMonth.of(2028, 3),
                PrefetchProfile.COVERAGE,
                DecisionCause.SELECTED,
            )
        populate(change = true)
        var report: ReplayReport? = null
        val state = planner(observer = DecisionObserver { _, _, r -> report = r }).evaluate()
        assertEquals(1, report!!.coverage.openings.fresh)
        assertEquals(1, report!!.coverage.staleReads)
        assertEquals(DecisionCause.REPEAT_STALE, state.cause)
        assertEquals(PrefetchProfile.DEMAND, state.profile)
    }

    @Test
    fun reliableInvalidationAvoidsStaleRepeat() = runBlocking {
        populate(change = true)
        assertEquals(PrefetchProfile.COVERAGE, planner(push = true).evaluate().profile)
    }

    @Test
    fun ignorePartialFirstMonth() = runBlocking {
        clock.value = start.plusSeconds(1)
        val late = AccessJournal<Int>("s", zone, clock)
        populate(late)
        assertEquals(DecisionCause.INCOMPLETE, planner(late).evaluate().cause)
    }

    @Test
    fun overflowInvalidatesWholeBatch() = runBlocking {
        val short = AccessJournal<Int>("s", zone, clock, 1)
        populate(short)
        assertEquals(DecisionCause.INCOMPLETE, planner(short).evaluate().cause)
    }

    @Test
    fun missingChangesPreventPromotion() = runBlocking {
        populate()
        assertEquals(DecisionCause.INCOMPLETE, planner(complete = false).evaluate().cause)
    }

    @Test
    fun unknownKeyCannotBeSilentlyDropped() = runBlocking {
        populate(key = 2)
        assertEquals(DecisionCause.INCOMPLETE, planner().evaluate().cause)
    }

    @Test
    fun noVisitsNeverPromote() = runBlocking {
        clock.value = end
        assertEquals(DecisionCause.INSUFFICIENT, planner().evaluate().cause)
    }

    @Test
    fun concurrentWritersEmitOneDecision() = runBlocking {
        populate()
        val count = AtomicInteger()
        val recorder = DecisionObserver { _, _, _ -> count.incrementAndGet() }
        val results = List(12) { async { planner(observer = recorder).evaluate() } }.awaitAll()
        assertEquals(1, results.distinct().size)
        assertEquals(1, count.get())
    }

    @Test
    fun telemetryCannotUndoCommit() = runBlocking {
        populate()
        val value = planner(observer = DecisionObserver { _, _, _ -> error("offline") }).evaluate()
        assertEquals(value, store.state)
    }

    @Test
    fun failedDatabaseCanRetryWithoutNewReads() = runBlocking {
        populate()
        store.down = true
        assertTrue(planner().jobs(inputs(YearMonth.of(2028, 5))).isEmpty())
        val failures = AtomicInteger()
        val watcher =
            planner().start(this, Duration.ofMillis(10)) {
                failures.incrementAndGet()
                store.down = false
            }
        try {
            withTimeout(5000) { while (store.state == null) delay(10) }
        } finally {
            watcher.cancelAndJoin()
        }
        assertEquals(1, failures.get())
        assertEquals(PrefetchProfile.COVERAGE, store.state?.profile)
    }

    @Test
    fun activeProfileExpiresAndRejectsFutureState() {
        val saved =
            ProfileState(
                "s",
                zone,
                YearMonth.of(2028, 4),
                PrefetchProfile.COVERAGE,
                DecisionCause.SELECTED,
            )
        assertEquals(PrefetchProfile.DEMAND, saved.active(start, guard))
        assertEquals(
            PrefetchProfile.DEMAND,
            saved.active(end.plusSeconds(120), guard.copy(maxAge = Duration.ofMinutes(1))),
        )
    }

    @Test
    fun missingCurrentHistorySuppressesJobs() = runBlocking {
        populate()
        planner().evaluate()
        val request =
            TimingRequest(
                1,
                LocalDateTime.parse("2028-05-12T09:00"),
                TimingHistory(group, emptyMap()),
            )
        assertTrue(planner().jobs(listOf(request)).isEmpty())
    }

    @Test
    fun nextCycleCanRecoverAfterRollback() = runBlocking {
        populate(change = true)
        assertEquals(PrefetchProfile.DEMAND, planner().evaluate().profile)
        clock.value = Instant.parse("2028-05-12T09:00:00Z")
        journal.observe(CacheOnCue.create<Int, Int> { source(CacheDataSource { 42 }) }).use {
            it.get(1)
        }
        clock.value = Instant.parse("2028-06-01T00:00:00Z")
        assertEquals(PrefetchProfile.COVERAGE, planner().evaluate().profile)
    }
}
