package io.github.balus13.cacheoncue.scheduler

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.cohorts.PreparationWindow
import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

internal class TestClock(var time: Instant = Instant.EPOCH) : Clock() {
    override fun instant() = time

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(time, zone)

    fun advance(seconds: Long) {
        time = time.plusSeconds(seconds)
    }
}

internal fun task(id: String = "opaque", source: String = "a", end: Long = 600) =
    Work(source, Preparation(id, Tier.BACKING, Instant.EPOCH, Instant.ofEpochSecond(end)))

@OptIn(ExperimentalCoroutinesApi::class)
class SchedulerTest {
    private val clock = TestClock()
    private val rules = mapOf("a" to SourcePolicy(2), "b" to SourcePolicy(1))
    private val success = Executor { Outcome.SUCCESS }

    @Test
    fun civilWindowAcrossDSTUsesAbsoluteInstants() = runTest {
        val window = PreparationWindow(1, Tier.HOT, LocalTime.of(1, 0), LocalTime.of(4, 0))
        val (due, end) =
            window.resolve(
                LocalDate.of(2027, 3, 15),
                ZoneId.of("America/New_York"),
                Instant.EPOCH,
            )!!
        assertEquals(Duration.ofHours(2), Duration.between(due, end))
        val work = Work("a", Preparation("key", Tier.HOT, due, end))
        val queue = Scheduler(rules, success, clock)
        queue.enqueue(listOf(work, work.copy(source = "b")))
        clock.time = due.minusNanos(1)
        assertEquals(0, queue.tick())
        clock.time = due
        assertEquals(2, queue.tick())
        queue.enqueue(listOf(work.copy(job = work.job.copy(key = "late"))))
        clock.time = end
        assertEquals(0, queue.tick())
        assertEquals(1, queue.metrics().expired)
        assertEquals(3, queue.prune())
    }

    @Test
    fun atomicAdmissionAndCancellation() = runTest {
        val queue = Scheduler(rules, success, clock, capacity = 2)
        assertThrows(IllegalArgumentException::class.java) {
            queue.enqueue(listOf(task(), task(source = "bad")))
        }
        assertThrows(IllegalStateException::class.java) { queue.enqueue(List(3) { task("$it") }) }
        assertEquals(0, queue.metrics().waiting)
        val job = task()
        assertEquals(2, queue.enqueue(listOf(job, job, task("second"))))
        assertTrue(queue.cancel(job))
        assertFalse(queue.cancel(job))
        assertEquals(1, queue.tick())
        assertEquals(0, queue.enqueue(listOf(job, task("second"))))
        assertEquals(3L, queue.metrics().duplicates)
        assertEquals(1, queue.metrics().cancelled)
        assertEquals(0, queue.prune())
        assertFalse(job.toString().contains("opaque"))
    }

    @Test
    fun exponentialBackoffStopsAtCapAndAttemptLimit() = runTest {
        val policy = SourcePolicy(maxAttempts = 4, maxRetry = Duration.ofSeconds(8))
        val queue = Scheduler(mapOf("a" to policy), Executor { Outcome.RETRY }, clock)
        queue.enqueue(listOf(task()))
        for (seconds in listOf(5L, 8L, 8L)) {
            assertEquals(1, queue.tick())
            clock.advance(seconds - 1)
            assertEquals(0, queue.tick())
            clock.advance(1)
        }
        assertEquals(1, queue.tick())
        assertEquals(0, queue.tick())
        assertEquals(1, queue.metrics().failed)
        assertEquals(3L, queue.metrics().retries)
    }

    @Test
    fun noRetryAtDeadlineAndNoImplicitRetryOfUnknownFailures() = runTest {
        val queue =
            Scheduler(
                rules,
                Executor { if (it.source == "a") Outcome.RETRY else error("permanent") },
                clock,
            )
        queue.enqueue(listOf(task(end = 5), task(source = "b")))
        assertEquals(2, queue.tick())
        assertEquals(1, queue.metrics().failed)
        assertEquals(1, queue.metrics().expired)
    }

    @Test
    fun slowSourceDoesNotBlockOtherLoopsOrAdmitConcurrentWaves() = runTest {
        val gate = CompletableDeferred<Unit>()
        val queue =
            Scheduler(
                rules,
                Executor {
                    if (it.source == "a") gate.await()
                    Outcome.SUCCESS
                },
                clock,
            )
        queue.enqueue(List(5) { task("$it") } + List(4) { task("$it", "b") })
        val loop = launch { queue.run() }
        runCurrent()
        assertEquals(2, queue.metrics().running)
        assertFalse(queue.cancel(task("0")))
        assertThrows(IllegalStateException::class.java) { queue.close() }
        advanceTimeBy(4000)
        assertEquals(4, queue.metrics().succeeded)
        assertEquals(0, queue.tick())
        gate.complete(Unit)
        advanceTimeBy(4000)
        assertEquals(9, queue.metrics().succeeded)
        loop.cancelAndJoin()
        queue.close()
    }

    @Test
    fun overloadedSourceDoesNotPauseAnother() = runTest {
        var busy = true
        val queue =
            Scheduler(
                rules,
                Executor { if (it.source == "a" && busy) Outcome.OVERLOADED else Outcome.SUCCESS },
                clock,
            )
        queue.enqueue(listOf(task()))
        queue.tick()
        busy = false
        queue.enqueue(listOf(task("later"), task(source = "b")))
        clock.advance(59)
        assertEquals(1, queue.tick())
        assertNull(queue.pausedUntil("b"))
        assertEquals(Instant.ofEpochSecond(60), queue.pausedUntil("a"))
        clock.advance(1)
        assertEquals(2, queue.tick())
        assertEquals(1L, queue.metrics().overloads)
    }

    @Test
    fun cacheAdapterResolvesScopedKeysAndClassifiesErrors() = runTest {
        var calls = 0
        CacheOnCue.create<String, Int> {
                clock = this@SchedulerTest.clock
                dispatcher = StandardTestDispatcher(testScheduler)
                source { if (++calls == 1) throw java.io.IOException() else 42 }
            }
            .use { cache ->
                val executor =
                    cacheExecutor(
                        route = { if (it.source == "a") cache to "scoped" else null },
                        classify = {
                            if (it is java.io.IOException) Outcome.RETRY else Outcome.REJECTED
                        },
                    )
                val queue = Scheduler(rules, executor, clock)
                queue.enqueue(listOf(task(), task(source = "b")))
                queue.tick()
                clock.advance(5)
                queue.tick()
                assertEquals(1, queue.metrics().failed)
                assertEquals(1, queue.metrics().succeeded)
                assertEquals(42, cache.get("scoped"))
                assertEquals(2, calls)
            }
    }
}
