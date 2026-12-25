package io.github.balus13.cacheoncue

import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test

class AdaptiveMemoryTest {
    private fun value(i: Int) = Snapshot(i, Instant.EPOCH)

    @Test
    fun bothKindsOfReturnAdjustTargetWithoutServingGhostValues() {
        val s = AdaptiveMemoryStorage<Int, Int>(4, 2)
        fun put(i: Int) = s.writeAndEvict(i, value(i), Tier.HOT)
        repeat(4) { put(it) }
        assertEquals(2, s.recentTarget())
        assertEquals(0, put(4))
        assertNull(s.read(0))
        assertEquals(1, put(0))
        assertEquals(3, s.recentTarget())
        assertEquals(0, put(5))
        assertNull(s.tierOf(0))
        assertEquals(2, put(0))
        assertEquals(2, s.recentTarget())
        assertEquals(Tier.HOT, s.tierOf(0))
        s.write(0, value(99), Tier.BACKING)
        assertEquals(Tier.BACKING, s.tierOf(0))
        assertEquals(99, s.read(0)?.value)
        s.remove(2)
        put(2)
        assertEquals(2, s.recentTarget())
    }

    @Test
    fun scanResistanceAndHistoryBounds() {
        val s = AdaptiveMemoryStorage<Int, Int>(8, 0)
        repeat(3) {
            s.write(it, value(it), Tier.HOT)
            s.read(it)
        }
        for (i in 3..999) s.write(i, value(i), Tier.BACKING)
        repeat(3) { assertEquals(it, s.read(it)?.value) }
        assertEquals(8, s.historySize())
        assertNull(s.read(991))
        s.remove(991)
        assertEquals(7, s.historySize())
    }

    @Test
    fun replacementRemovalAndCapacityInvariants() {
        val random = Random(219)
        for (size in listOf(1, 2, 7, 32)) {
            val s = AdaptiveMemoryStorage<Int, Int>(size, size / 2)
            val resident = mutableMapOf<Int, Int>()
            repeat(10000) { n ->
                val key = random.nextInt(2 * size)
                when (random.nextInt(5)) {
                    0 -> {
                        s.remove(key)
                        resident.remove(key)
                    }
                    1 -> assertEquals(resident[key], s.read(key)?.value)
                    else -> {
                        val full = resident.size == size && key !in resident
                        val tier = if (n % 2 == 0) Tier.HOT else Tier.BACKING
                        val victim = s.writeAndEvict(key, value(n), tier)
                        assertEquals(full, victim != null)
                        if (victim != null) {
                            assertNotNull(resident.remove(victim))
                            assertNull(s.tierOf(victim))
                        }
                        resident[key] = n
                    }
                }
                check(s.historySize() in 0..size && s.recentTarget() in 0..size)
                check(resident.all { s.tierOf(it.key) != null })
                check(resident.keys.count { s.tierOf(it) == Tier.HOT } <= size / 2)
            }
        }
    }

    @Test
    fun observersSeeEviction() = runBlocking {
        withTimeout(5000) {
            CacheOnCue.create<String, String> {
                    storage = AdaptiveMemoryStorage(1, 1)
                    source { it }
                }
                .use { cache ->
                    val events = Channel<Snapshot<String>?>(Channel.UNLIMITED)
                    val watch = launch { cache.observe("a").collect { events.send(it) } }
                    check(events.receive() == null)
                    cache.get("a")
                    check(events.receive()?.value == "a")
                    cache.get("b")
                    check(events.receive() == null)
                    watch.cancelAndJoin()
                }
        }
    }
}
