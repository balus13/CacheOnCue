package io.github.balus13.cacheoncue

import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class StripedOrderTest {
    @Test
    fun bothOrdersMatchIndependentReferenceStores() {
        val random = Random(215)
        for (count in listOf(1, 2, 4, 8, 16, 32)) {
            repeat(20) { run ->
                val size = count + random.nextInt(90)
                val hot = if (run % 4 == 0) 0 else random.nextInt(count, size + 1)
                val striped = StripedMemoryStorage<Int, Int>(size, hot, count)
                val reference =
                    List(count) { i ->
                        fun share(n: Int) = n / count + if (i < n % count) 1 else 0
                        MemoryStorage<Int, Int>(share(size), share(hot))
                    }
                var key = 0
                repeat(10000) { step ->
                    if (random.nextInt(3) != 0) key = random.nextInt(-size, size)
                    val model = reference[(key xor (key ushr 16)) and (count - 1)]
                    when (random.nextInt(10)) {
                        in 0..4 -> assertEquals(model.read(key), striped.read(key))
                        9 -> {
                            model.remove(key)
                            striped.remove(key)
                        }
                        else -> {
                            val tier = if (random.nextBoolean()) Tier.BACKING else Tier.HOT
                            val value = Snapshot(step, Instant.EPOCH)
                            assertEquals(
                                model.writeAndEvict(key, value, tier),
                                striped.writeAndEvict(key, value, tier),
                            )
                        }
                    }
                    assertEquals(model.tierOf(key), striped.tierOf(key))
                }
            }
        }
    }

    @Test
    fun diagnosticProbesNeverPromoteAndReplacementRevokesRepeatedHit() {
        val store = StripedMemoryStorage<String, Int>(3, 2, 1)
        fun write(key: String, value: Int) =
            store.writeAndEvict(key, Snapshot(value, Instant.EPOCH), Tier.HOT)
        write("a", 1)
        write("b", 2)
        assertEquals(Tier.HOT, store.tierOf("a"))
        write("c", 3)
        assertEquals(Tier.BACKING, store.tierOf("a"))
        assertEquals("a", write("d", 4))
        repeat(4) { assertEquals(2, store.read("b")?.value) }
        write(String(charArrayOf('b')), 5)
        repeat(4) { assertEquals(5, store.read("b")?.value) }
        store.remove("b")
        assertNull(store.read("b"))
    }

    @Test
    fun tierProbeDoesNotCompareUnrelatedHotKeys() {
        var comparisons = 0
        class Key(val id: Int) {
            override fun hashCode() = id

            override fun equals(other: Any?): Boolean {
                comparisons++
                return other is Key && other.id == id
            }
        }
        val store = StripedMemoryStorage<Key, Int>(512, 256, 1)
        repeat(512) { store.write(Key(it), Snapshot(it, Instant.EPOCH), Tier.HOT) }
        comparisons = 0
        assertEquals(Tier.BACKING, store.tierOf(Key(0)))
        assertEquals(Tier.HOT, store.tierOf(Key(256)))
        assertNull(store.tierOf(Key(513)))
        assertTrue(comparisons <= 2)
        assertEquals(0, store.writeAndEvict(Key(512), Snapshot(512, Instant.EPOCH), Tier.HOT)?.id)
        assertEquals(Tier.BACKING, store.tierOf(Key(256)))
    }
}
