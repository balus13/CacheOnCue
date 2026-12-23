package io.github.balus13.cacheoncue

import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

private class ManualClock(var now: Instant = Instant.EPOCH) : Clock() {
    override fun instant() = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)

    fun advance(seconds: Long) {
        now = now.plusSeconds(seconds)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeTest {
    private fun TestScope.createCache(
        block: CacheConfig<String, Int>.() -> Unit
    ): Cache<String, Int> {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        return CacheOnCue.create {
            dispatcher = testDispatcher
            block()
        }
    }

    @Test
    fun aClockRollbackOrExpiryRequiresAnExtraLoadEvenWithoutInvalidation() = runTest {
        val time = ManualClock()
        var calls = 0
        createCache {
                clock = time
                maxAge = Duration.ofSeconds(60)
                source { ++calls }
            }
            .use { cache ->
                assertEquals(1, cache.get("key"))
                time.now = time.now.minusNanos(1)
                assertEquals(2, cache.get("key"))
                time.advance(60)
                assertEquals(2, cache.get("key"))
                time.now = time.now.plusNanos(1)
                assertEquals(3, cache.get("key"))
                assertEquals(3, calls)
            }
    }

    @Test
    fun automaticRefreshRequiresOptIn() = runTest {
        val time = ManualClock()
        var calls = 0
        createCache {
                clock = time
                source { ++calls }
            }
            .use { cache ->
                assertEquals(1, cache.get("a"))
                time.advance(901)
                assertEquals(1, cache.get("a"))
                runCurrent()
                assertEquals(1, calls)
            }
    }

    @Test
    fun requiredSourceAndBounds() {
        assertThrows(IllegalArgumentException::class.java) { CacheOnCue.create<String, Int> {} }
        assertThrows(IllegalArgumentException::class.java) {
            CacheOnCue.create<String, Int> {
                source { 1 }
                maxPendingKeys = 0
            }
        }
        assertThrows(IllegalArgumentException::class.java) { MemoryStorage<String, Int>(1, 2) }
    }

    @Test
    fun sharedLoadSurvivesOneCancelledReader() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        createCache {
                source {
                    calls++
                    gate.await()
                    42
                }
            }
            .use { cache ->
                val results = List(32) { async { cache.get("key") } }
                runCurrent()
                results.first().cancelAndJoin()
                gate.complete(Unit)
                assertEquals(List(31) { 42 }, results.drop(1).awaitAll())
                assertEquals(1, calls)
            }
    }

    @Test
    fun forceAndExpiry() = runTest {
        val time = ManualClock()
        var calls = 0
        createCache {
                clock = time
                source { ++calls }
                refreshAfter = null
                maxAge = Duration.ofSeconds(10)
            }
            .use { cache ->
                assertEquals(1, cache.get("a"))
                time.advance(10)
                assertEquals(1, cache.get("a"))
                time.advance(1)
                assertEquals(2, cache.get("a"))
                assertEquals(3, cache.refresh("a").value)
                cache.invalidate("a")
                assertEquals(4, cache.get("a"))
            }
    }

    @Test
    fun backgroundChangeReachesExistingCollectorAndCloseCompletesIt() = checkBackground(false)

    @Test
    fun stripedBackgroundRefreshStillReachesObserver() = checkBackground(true)

    private fun checkBackground(striped: Boolean) = runTest {
        val time = ManualClock()
        var balance = 100
        val cache = createCache {
            if (striped) storage = StripedMemoryStorage(8, 2, 2)
            clock = time
            refreshAfter = Duration.ofMinutes(15)
            source { balance }
        }
        assertEquals(100, cache.get("a"))
        val events = mutableListOf<Int?>()
        val observer = launch { cache.observe("a").map { it?.value }.toList(events) }
        runCurrent()
        balance = 120
        time.advance(900)
        assertEquals(100, cache.get("a"))
        runCurrent()
        cache.invalidate("a")
        runCurrent()
        cache.close()
        observer.join()
        assertEquals(listOf(100, 120, null), events)
        assertTrue(runCatching { cache.get("a") }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun failedRevalidationRespectsCooldownAndManualOverride() = runTest {
        val time = ManualClock()
        var calls = 0
        var errors = 0
        createCache {
                clock = time
                source {
                    if (++calls == 2) {
                        error("offline")
                    }
                    calls
                }
                refreshAfter = Duration.ofMinutes(15)
                onBackgroundFailure = { _, _ -> errors++ }
            }
            .use { cache ->
                cache.get("a")
                time.advance(901)
                repeat(3) {
                    assertEquals(1, cache.get("a"))
                    runCurrent()
                }
                assertEquals(2, calls)
                assertEquals(1, errors)
                assertEquals(3, cache.refresh("a").value)
            }
    }

    @Test
    fun invalidationFencesNonCooperativeLoad() = runTest {
        val release = CompletableDeferred<Unit>()
        var calls = 0
        createCache {
                source {
                    if (++calls == 1) {
                        withContext(NonCancellable) { release.await() }
                        1
                    } else {
                        2
                    }
                }
            }
            .use { cache ->
                val old = async { cache.get("a") }
                runCurrent()
                cache.invalidate("a")
                assertEquals(2, cache.get("a"))
                release.complete(Unit)
                old.join()
                assertTrue(old.isCancelled)
                assertEquals(2, cache.get("a"))
            }
    }

    @Test
    fun boundedAdmissionAndPerKeyIsolation() = runTest {
        val gate = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        createCache {
                maxConcurrentLoads = 1
                maxPendingKeys = 2
                source { key ->
                    peak = maxOf(peak, ++active)
                    try {
                        gate.await()
                        key.length
                    } finally {
                        active--
                    }
                }
            }
            .use { cache ->
                val a = async { cache.get("a") }
                val b = async { cache.get("bb") }
                runCurrent()
                assertTrue(runCatching { cache.get("ccc") }.exceptionOrNull() is CacheBusyException)
                gate.complete(Unit)
                assertEquals(listOf(1, 2), awaitAll(a, b))
                assertEquals(1, peak)
            }
    }

    @Test
    fun timedOutLoadReleasesSlot() = runTest {
        var calls = 0
        createCache {
                timeout = Duration.ofSeconds(1)
                source {
                    if (++calls == 1) {
                        delay(2000)
                    }
                    calls
                }
            }
            .use { cache ->
                assertTrue(
                    runCatching { cache.get("a") }.exceptionOrNull() is TimeoutCancellationException
                )
                assertEquals(2, cache.get("a"))
            }
    }

    @Test
    fun prefetchAndHotEviction() = runTest {
        val store = MemoryStorage<String, Int>(2, 1)
        val time = ManualClock()
        var calls = 0
        val job = Preparation("a", Tier.BACKING, time.now.plusSeconds(1), time.now.plusSeconds(10))
        createCache {
                clock = time
                storage = store
                source { ++calls }
            }
            .use { cache ->
                assertFalse(cache.prepare(job))
                time.advance(1)
                assertTrue(cache.prepare(job))
                assertEquals(Tier.BACKING, store.tierOf("a"))
                assertTrue(cache.prepare(job.copy(tier = Tier.HOT)))
                assertEquals(Tier.HOT, store.tierOf("a"))
                cache.get("b")
                assertEquals(Tier.BACKING, store.tierOf("a"))
                assertEquals(2, cache.get("a"))
                cache.get("c")
                assertNull(store.tierOf("b"))
                time.advance(9)
                assertFalse(cache.prepare(job))
                assertEquals(4, calls)
            }
    }

    @Test
    fun closeCancelsPendingWorkAndRejectsNewLoads() = runTest {
        var started = false
        val cache = createCache {
            source {
                started = true
                awaitCancellation()
            }
        }
        val reader = async { cache.get("a") }
        runCurrent()
        assertTrue(started)
        cache.close()
        cache.close()
        reader.join()
        assertTrue(reader.isCancelled)
        assertTrue(runCatching { cache.refresh("b") }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun anotherReaderCanJoinTheScheduledRefresh() = runTest {
        val time = ManualClock()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        createCache {
                clock = time
                source {
                    if (++calls == 2) {
                        gate.await()
                    }
                    calls
                }
            }
            .use { cache ->
                cache.get("a")
                time.advance(901)
                assertEquals(1, cache.get("a"))
                val forced = async { cache.refresh("a") }
                runCurrent()
                assertEquals(2, calls)
                gate.complete(Unit)
                assertEquals(2, forced.await().value)
            }
    }

    @Test
    fun storeRejectionDoesNotPublishAndNextReadCanRetry() = runTest {
        var reject = true
        val backing = MemoryStorage<String, Int>()
        val store =
            object : CacheStorage<String, Int> by backing {
                override fun write(key: String, snapshot: Snapshot<Int>, tier: Tier) {
                    if (reject) {
                        error("store busy")
                    }
                    backing.write(key, snapshot, tier)
                }
            }
        createCache {
                storage = store
                source { 42 }
            }
            .use { cache ->
                assertTrue(runCatching { cache.get("a") }.isFailure)
                assertNull(cache.observe("a").first())
                reject = false
                assertEquals(42, cache.get("a"))
            }
    }

    @Test
    fun newCollectorCannotReplayAnExpiredValue() = runTest {
        val time = ManualClock()
        createCache {
                clock = time
                maxAge = Duration.ofSeconds(1)
                source { 42 }
            }
            .use { cache ->
                cache.get("a")
                val observer = launch { cache.observe("a").collect {} }
                runCurrent()
                time.advance(2)
                assertNull(cache.observe("a").first())
                observer.cancelAndJoin()
            }
    }
}
