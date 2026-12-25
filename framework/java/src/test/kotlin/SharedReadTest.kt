package io.github.balus13.cacheoncue.jdk

import java.time.Duration
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class SharedReadTest {
    @Test(timeout = 20000) fun concurrentReadersRespectCompletedMutations() = checkMutations(false)

    @Test(timeout = 20000) fun stripedReadersRespectCompletedMutations() = checkMutations(true)

    private fun checkMutations(striped: Boolean) {
        val generation = AtomicInteger()
        val readers = Executors.newFixedThreadPool(4)
        val cache =
            CacheOnCue.builder<String, Int>()
                .apply { if (striped) stripedCapacity(64, 16, 8) }
                .source { generation.incrementAndGet() }
                .build()
        try {
            val ready = CountDownLatch(4)
            val stop = CountDownLatch(1)
            val minimum = AtomicInteger(1)
            repeat(10) { assertEquals(1, cache.get("k")) }
            val tasks =
                List(4) {
                    readers.submit {
                        ready.countDown()
                        while (stop.count > 0) {
                            val floor = minimum.get()
                            val observed = cache.get("k")
                            check(observed >= floor)
                        }
                    }
                }
            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                repeat(50) {
                    val next = cache.refresh("k").value
                    minimum.set(next)
                    assertEquals(next, cache.get("k"))
                }
            } finally {
                stop.countDown()
            }
            tasks.forEach { it.get(5, TimeUnit.SECONDS) }
            cache.invalidate("k")
            assertEquals(52, cache.get("k"))
            repeat(10) { assertEquals(52, cache.get("k")) }
            cache.close()
            assertThrows(IllegalStateException::class.java) { cache.get("k") }
        } finally {
            cache.close()
            readers.shutdownNow()
        }
    }

    @Test(timeout = 10000)
    fun rotatingKeysAndEquivalentInstancesKeepLruOrder() {
        val calls = AtomicInteger()
        CacheOnCue.builder<String, Int>()
            .capacity(2, 1)
            .source { calls.incrementAndGet() }
            .build()
            .use { cache ->
                val key = "a"
                repeat(10) { assertEquals(1, cache.get(key)) }
                assertEquals(2, cache.get("b"))
                repeat(10) { assertEquals(1, cache.get(String(charArrayOf('a')))) }
                assertEquals(3, cache.get("c"))
                assertEquals(1, cache.get(key))
                assertEquals(4, cache.get("b"))
                repeat(10) { cache.get("b") }
                cache.invalidate("b")
                assertEquals(5, cache.get("b"))
            }
    }

    @Test(timeout = 10000) fun aPublishedHitExpires() = checkExpiry(false)

    @Test(timeout = 10000) fun stripedHitExpires() = checkExpiry(true)

    private fun checkExpiry(striped: Boolean) {
        val calls = AtomicInteger()
        CacheOnCue.builder<String, Int>()
            .apply { if (striped) stripedCapacity(8, 0, 4) }
            .maxAge(Duration.ofMillis(100))
            .source { calls.incrementAndGet() }
            .build()
            .use { cache ->
                repeat(8) { cache.get("a") }
                val last = calls.get()
                Thread.sleep(130)
                assertTrue(cache.get("a") > last)
            }
    }
}
