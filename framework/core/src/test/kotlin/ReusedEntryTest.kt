package io.github.balus13.cacheoncue

import java.time.Instant
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class ReusedEntryTest {
    @Test(timeout = 20000)
    fun concurrentReadersNeverObserveTornOrEarlierReplacements() {
        val store = StripedMemoryStorage<Int, Int>(16, 8, 4)
        fun write(n: Int) {
            val tier = if (n % 2 == 0) Tier.HOT else Tier.BACKING
            store.write(1, Snapshot(n, Instant.ofEpochSecond(n.toLong())), tier)
        }
        write(0)
        val pool = Executors.newFixedThreadPool(4)
        val start = CyclicBarrier(5)
        try {
            val readers =
                List(4) {
                    pool.submit {
                        start.await(5, TimeUnit.SECONDS)
                        var prior = 0
                        repeat(50000) {
                            val item = checkNotNull(store.read(1))
                            check(
                                item.value >= prior &&
                                    item.verifiedAt.epochSecond == item.value.toLong()
                            )
                            prior = item.value
                        }
                    }
                }
            start.await(5, TimeUnit.SECONDS)
            for (n in 1..10000) write(n)
            readers.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(10000, store.read(1)?.value)
        assertEquals(Tier.HOT, store.tierOf(1))
        store.remove(1)
        repeat(8) { assertNull(store.read(1)) }
        assertNull(store.tierOf(1))
        write(10001)
        assertEquals(Tier.BACKING, store.tierOf(1))
        assertEquals(10001, store.read(1)?.value)
    }
}
