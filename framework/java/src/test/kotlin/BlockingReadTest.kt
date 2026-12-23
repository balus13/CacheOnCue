package io.github.balus13.cacheoncue.jdk

import io.github.balus13.cacheoncue.Cache
import java.time.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class BlockingReadTest {
    @Test(timeout = 10000)
    fun freshBoundaryRollbackAndInvalidation() {
        var now = Instant.EPOCH
        val clock =
            object : Clock() {
                override fun instant() = now

                override fun getZone() = ZoneOffset.UTC

                override fun withZone(zone: ZoneId) = fixed(now, zone)
            }
        val calls = AtomicInteger()
        CacheOnCue.builder<String, Int>()
            .clock(clock)
            .maxAge(Duration.ofSeconds(10))
            .source { calls.incrementAndGet() }
            .build()
            .use { cache ->
                assertEquals(1, cache.read("k").value)
                now = now.plusSeconds(10)
                assertEquals(1, cache.get("k"))
                now = now.plusNanos(1)
                assertEquals(2, cache.read("k").value)
                now = Instant.EPOCH
                assertEquals(3, cache.get("k"))
                cache.invalidate("k")
                assertEquals(4, cache.read("k").value)
                assertEquals(4, calls.get())
            }
    }

    @Test(timeout = 10000)
    fun wrappedCacheRetainsCustomGet() {
        val runtime = io.github.balus13.cacheoncue.CacheOnCue.create<String, Int> { source { 17 } }
        val custom =
            object : Cache<String, Int> by runtime {
                override suspend fun get(key: String) = 23
            }
        CacheOnCue.wrap(custom).use {
            assertEquals(23, it.get("k"))
            assertEquals(17, it.read("k").value)
        }
    }

    @Test(timeout = 10000)
    fun blockingHitDuringAsyncRefresh() {
        val calls = AtomicInteger()
        val pending = CompletableFuture<Int>()
        val started = CountDownLatch(1)
        CacheOnCue.builder<String, Int>()
            .asyncSource {
                if (calls.incrementAndGet() == 1) CompletableFuture.completedFuture(17)
                else pending.also { started.countDown() }
            }
            .build()
            .use { cache ->
                assertEquals(17, cache.get("k"))
                val refresh = cache.refreshAsync("k")
                assertTrue(started.await(5, TimeUnit.SECONDS))
                assertEquals(17, cache.read("k").value)
                pending.complete(23)
                assertEquals(23, refresh.get(5, TimeUnit.SECONDS).value)
                assertEquals(23, cache.get("k"))
                assertEquals(2, calls.get())
            }
    }
}
