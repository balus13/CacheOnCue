package io.github.balus13.cacheoncue.storage

import io.github.balus13.cacheoncue.*
import java.time.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

private class FakeLedger : Ledger {
    val heads = mutableMapOf<String, Head>()
    val values = mutableMapOf<UUID, ByteArray>()

    override fun head(key: String) = heads[key]

    override fun payload(key: String, revision: UUID) =
        values[revision]?.takeIf { head(key)?.revision == revision }

    override fun commit(key: String, expected: UUID?, time: Instant, bytes: ByteArray): UUID? {
        if (head(key)?.revision != expected) return null
        val id = UUID.randomUUID()
        heads[key] = Head(id, time, digest(bytes))
        values[id] = bytes
        return id
    }

    override fun invalidate(key: String) {
        heads[key] = Head(UUID.randomUUID(), null, null)
    }
}

private class Hot : HotSnapshots {
    val data = mutableMapOf<UUID, ByteArray>()

    var onRead: (() -> Unit)? = null

    override fun get(revision: UUID): ByteArray? {
        onRead?.invoke()
        return data[revision]
    }

    override fun put(revision: UUID, payload: ByteArray) {
        data[revision] = payload
    }
}

private class Time : Clock() {
    var now = Instant.EPOCH

    override fun instant() = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
}

@OptIn(ExperimentalCoroutinesApi::class)
class TieredCacheTest {
    private val db = FakeLedger()
    private val hot = Hot()
    private val time = Time()
    private var calls = 0

    private fun TestScope.cache(
        policy: StoragePolicy = StoragePolicy(),
        fetch: suspend (String) -> String = { "v${++calls}" },
    ) =
        TieredCache(
            db,
            hot,
            TextCodec,
            CacheDataSource { fetch(it) },
            policy,
            time,
            StandardTestDispatcher(testScheduler),
        )

    @Test
    fun supersededHotReadDoesNotScheduleAnObsoleteSourceLoad() = runTest {
        cache().use { c ->
            assertEquals("v1", c.get("k"))
            time.now = time.now.plusSeconds(900)
            val old = db.head("k")!!.revision
            hot.onRead = {
                hot.onRead = null
                checkNotNull(db.commit("k", old, time.now, "peer".encodeToByteArray()))
            }
            assertEquals("v1", c.get("k"))
            advanceUntilIdle()
            assertEquals("peer", c.get("k"))
            assertEquals(1, calls)
            assertEquals(0L, c.metrics().counts[StorageEvent.CONFLICT])
            assertEquals(0L, c.metrics().counts[StorageEvent.BACKGROUND_FAILURE])
        }
    }

    @Test
    fun aDayOfQuarterHourlyRefreshesSurvivesRepeatedHotEviction() = runTest {
        cache {
                delay(10)
                "v${++calls}"
            }
            .use { c ->
                assertEquals("v1", c.get("k"))
                repeat(96) { quarter ->
                    time.now = time.now.plusSeconds(899)
                    assertEquals("v${quarter + 1}", c.get("k"))
                    if (quarter % 2 == 0) hot.data.clear()
                    time.now = time.now.plusSeconds(1)
                    val wave = List(32) { async { c.get("k") } }.awaitAll()
                    assertEquals(setOf("v${quarter + 1}"), wave.toSet())
                    advanceUntilIdle()
                    assertEquals("v${quarter + 2}", c.get("k"))
                    assertEquals(quarter + 2, calls)
                }
                assertEquals(97L, c.metrics().counts[StorageEvent.SOURCE_CALL])
                assertEquals(0L, c.metrics().counts[StorageEvent.BACKGROUND_FAILURE])
                assertEquals(48L, c.metrics().counts[StorageEvent.BACKING_HIT])
            }
    }

    @Test
    fun oneFetchAndPromotionForConcurrentMisses() = runTest {
        cache {
                delay(10)
                "v${++calls}"
            }
            .use { c ->
                val results = List(50) { async { c.get("k") } }.awaitAll()
                assertEquals(setOf("v1"), results.toSet())
                assertEquals(1, calls)
                assertEquals(1L, c.metrics().counts[StorageEvent.PROMOTION])
            }
    }

    @Test
    fun slowFetchDoesNotBlockAnotherKey() = runTest {
        val gate = CompletableDeferred<Unit>()
        cache {
                if (it == "slow") gate.await()
                it
            }
            .use { c ->
                val slow = async { c.get("slow") }
                runCurrent()
                assertEquals("fast", c.get("fast"))
                assertFalse(slow.isCompleted)
                gate.complete(Unit)
                slow.await()
            }
        Unit
    }

    @Test
    fun serveAndRefreshThenObserveNewVersion() = runTest {
        cache {
                delay(10)
                "v${++calls}"
            }
            .use { c ->
                assertEquals("v1", c.get("k"))
                time.now = time.now.plusSeconds(900)
                repeat(10) { assertEquals("v1", c.get("k")) }
                advanceUntilIdle()
                assertEquals("v2", c.get("k"))
                assertEquals(2, calls)
            }
    }

    @Test
    fun failureCooldownDoesNotBlockManualRefresh() = runTest {
        cache {
                if (++calls == 2) error("outage")
                "v$calls"
            }
            .use { c ->
                c.get("k")
                time.now = time.now.plusSeconds(900)
                repeat(3) {
                    assertEquals("v1", c.get("k"))
                    advanceUntilIdle()
                }
                assertEquals(1L, c.metrics().counts[StorageEvent.BACKGROUND_FAILURE])
                assertEquals("v3", c.refresh("k").value)
            }
    }

    @Test
    fun expiredAndFutureValuesAreNeverServed() = runTest {
        cache(StoragePolicy(maxAge = Duration.ofSeconds(3), refreshAfter = null)).use { c ->
            c.get("k")
            time.now = time.now.plusSeconds(3)
            assertEquals("v1", c.get("k"))
            time.now = time.now.plusNanos(1)
            assertEquals("v2", c.get("k"))
            time.now = Instant.EPOCH
            assertEquals("v3", c.get("k"))
        }
    }

    @Test
    fun missingRowInvalidationFencesAnInFlightInsert() = runTest {
        cache {
                delay(20)
                "late"
            }
            .use { c ->
                val late = async { runCatching { c.get("k") } }
                runCurrent()
                c.invalidateAsync("k")
                assertTrue(late.await().exceptionOrNull() is RevisionConflict)
                assertNull(db.head("k")!!.time)
                assertTrue(hot.data.isEmpty())
            }
    }

    @Test
    fun corruptedBackingBytesDoNotReachDecoder() = runTest {
        cache().use { c ->
            c.get("k")
            hot.data.clear()
            db.values[db.head("k")!!.revision] = byteArrayOf(0)
            assertTrue(runCatching { c.get("k") }.isFailure)
            assertEquals(1, calls)
            assertTrue(hot.data.isEmpty())
        }
    }

    @Test
    fun localObservationDoesNotFetchAndTerminatesOnClose() = runTest {
        val c = cache()
        val values = mutableListOf<String?>()
        val observer = launch { c.observe("k").collect { values.add(it?.value) } }
        runCurrent()
        assertEquals(0, calls)
        c.get("k")
        runCurrent()
        c.invalidateAsync("k")
        runCurrent()
        c.close()
        observer.join()
        assertEquals(listOf(null, "v1", null), values)
    }

    @Test
    fun lateAndEarlyPreparationsDoNoWork() = runTest {
        cache().use { c ->
            val job =
                Preparation("k", Tier.BACKING, Instant.ofEpochSecond(1), Instant.ofEpochSecond(10))
            assertFalse(c.prepare(job))
            time.now = job.deadline
            assertFalse(c.prepare(job))
            assertEquals(0, calls)
        }
    }

    @Test
    fun staleHotPreparationRevalidates() = runTest {
        cache().use { c ->
            val job = Preparation("k", Tier.BACKING, Instant.EPOCH, Instant.ofEpochSecond(5000))
            assertTrue(c.prepare(job))
            assertTrue(hot.data.isEmpty())
            time.now = Instant.ofEpochSecond(901)
            assertTrue(c.prepare(job.copy(tier = Tier.HOT)))
            assertEquals("v2", c.get("k"))
        }
    }

    @Test
    fun saturatedQueueSignalsSchedulerOverload() = runTest {
        cache(StoragePolicy(pending = 1)) {
                delay(20)
                it
            }
            .use { c ->
                val active = async { c.get("busy") }
                runCurrent()
                assertTrue(runCatching { c.get("next") }.exceptionOrNull() is CacheBusyException)
                assertEquals("busy", active.await())
                assertEquals("next", c.get("next"))
            }
    }

    @Test
    fun strictReaderRejectsInvalidatedHotCopy() = runTest {
        cache().use { c ->
            c.get("k")
            c.get("k")
            db.invalidate("k")
            assertEquals("v2", c.get("k"))
            assertEquals(0L, c.metrics().counts[StorageEvent.REUSED_HEAD])
        }
    }

    @Test
    fun boundedReaderCannotExtendWindowOnHits() = runTest {
        cache(StoragePolicy(revisionReuse = Duration.ofSeconds(3))).use { c ->
            c.get("k")
            c.get("k")
            db.invalidate("k")
            time.now = Instant.ofEpochSecond(2)
            assertEquals("v1", c.get("k"))
            time.now = Instant.ofEpochSecond(3)
            assertEquals("v2", c.get("k"))
        }
    }

    @Test
    fun localInvalidationClearsHintsImmediately() = runTest {
        cache(StoragePolicy(revisionReuse = Duration.ofMinutes(1))).use { c ->
            c.get("k")
            c.get("k")
            c.invalidateAsync("k")
            assertEquals("v2", c.get("k"))
        }
    }

    @Test
    fun missingHotCopyDiscardsStaleHintAndRechecksLedger() = runTest {
        cache(StoragePolicy(revisionReuse = Duration.ofMinutes(1))).use { c ->
            c.get("k")
            c.get("k")
            db.invalidate("k")
            hot.data.clear()
            assertEquals("v2", c.get("k"))
        }
    }

    @Test
    fun peerChangesClearWatchedValueAndRespectCapacity() = runTest {
        cache(StoragePolicy(revisionReuse = Duration.ofMinutes(1), revisionCapacity = 1)).use { c ->
            val values = mutableListOf<String?>()
            val observer = launch { c.observe("b").collect { values.add(it?.value) } }
            runCurrent()
            for (k in listOf("a", "b")) {
                c.get(k)
                c.get(k)
            }
            runCurrent()
            db.invalidate("a")
            db.invalidate("b")
            assertEquals(1, c.synchronizeRevisions())
            runCurrent()
            assertEquals(null, values.last())
            assertTrue("v2" in values)
            assertEquals("v3", c.get("a"))
            observer.cancelAndJoin()
        }
    }

    @Test
    fun rejectBadConfiguration() {
        assertThrows(IllegalArgumentException::class.java) { StoragePolicy(concurrency = 0) }
        assertThrows(IllegalArgumentException::class.java) {
            StoragePolicy(refreshAfter = Duration.ZERO)
        }
        assertThrows(IllegalArgumentException::class.java) { RedisSnapshots(0, "secret") }
        assertThrows(IllegalArgumentException::class.java) { validateId("bad key") }
    }
}
