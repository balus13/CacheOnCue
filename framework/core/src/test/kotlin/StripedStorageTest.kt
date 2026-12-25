package io.github.balus13.cacheoncue

import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test

class StripedStorageTest {
    @Test
    fun budgetsAndTierOrder() {
        val store = StripedMemoryStorage<Int, Int>(5, 3, 2)
        fun add(k: Int) = store.writeAndEvict(k, Snapshot(k, Instant.EPOCH), Tier.HOT)
        for (k in 0..4) assertNull(add(k))
        assertEquals(Tier.BACKING, store.tierOf(0))
        assertEquals(Tier.BACKING, store.tierOf(1))
        repeat(8) { assertEquals(0, store.read(0)?.value) }
        assertEquals(2, add(6))
        assertEquals(1, add(5))
        assertNull(store.read(2))
        assertNull(store.read(1))
        assertEquals(Tier.HOT, store.tierOf(4))
        assertEquals(Tier.HOT, store.tierOf(6))
        repeat(8) { store.read(6) }
        store.write(6, Snapshot(42, Instant.EPOCH), Tier.BACKING)
        assertEquals(42, store.read(6)?.value)
        assertEquals(Tier.BACKING, store.tierOf(6))
        repeat(8) { store.read(6) }
        store.remove(6)
        assertNull(store.read(6))
    }

    @Test
    fun configurationAndCollisions() {
        for ((total, hot, parts) in
            listOf(
                Triple(4, 0, 0),
                Triple(4, 1, 2),
                Triple(4, 4, 3),
                Triple(3, 0, 4),
                Triple(4, 5, 2),
            )) {
            assertThrows(IllegalArgumentException::class.java) {
                StripedMemoryStorage<String, Int>(total, hot, parts)
            }
        }
        val store = StripedMemoryStorage<String, Int>(2, 0, 2)
        store.write("Aa", Snapshot(1, Instant.EPOCH), Tier.HOT)
        assertEquals(Tier.BACKING, store.tierOf("Aa"))
        assertEquals("Aa", store.writeAndEvict("BB", Snapshot(2, Instant.EPOCH), Tier.HOT))
        assertNull(store.read("Aa"))
        assertEquals(2, store.read("BB")?.value)
    }

    @Test
    fun evictionSignalsOnlyTheAffectedStripe() = runBlocking {
        withTimeout(5000) {
            CacheOnCue.create<Int, Int> {
                    storage = StripedMemoryStorage(2, 0, 2)
                    source { it }
                }
                .use { cache ->
                    val events = Channel<Snapshot<Int>?>(Channel.UNLIMITED)
                    val watch = launch { cache.observe(0).collect { events.send(it) } }
                    check(events.receive() == null)
                    repeat(6) { cache.get(0) }
                    check(events.receive()?.value == 0)
                    cache.get(1)
                    check(events.tryReceive().isFailure)
                    cache.get(2)
                    check(events.receive() == null)
                    watch.cancelAndJoin()
                }
        }
    }
}
