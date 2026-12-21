package io.github.balus13.cacheoncue.jdk

import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class BridgeTest {
    @Test(timeout = 10000)
    fun cancelWaiterAndKeepSharedLoad() {
        val result = CompletableFuture<Int>()
        val started = CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val cache =
            CacheOnCue.builder<String, Int>()
                .asyncSource {
                    calls.incrementAndGet()
                    started.countDown()
                    result
                }
                .build()
        cache.use {
            val first = cache.getAsync("item")
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val second = cache.readAsync("item")
            assertTrue(first.cancel(true))
            assertTrue(result.complete(42))
            assertEquals(42, second.get().value)
            assertEquals(1, calls.get())
        }
        assertThrows(IllegalStateException::class.java) { cache.get("item") }
        assertThrows(CancellationException::class.java) {
            cache.getAsync("item").get(5, TimeUnit.SECONDS)
        }
    }

    @Test(timeout = 10000)
    fun failureAndIndependentBuilds() {
        val builder = CacheOnCue.builder<String, Int>().source { error("source") }
        builder.build().use { first ->
            builder
                .source { 12 }
                .build()
                .use { second ->
                    val failure =
                        assertThrows(ExecutionException::class.java) { first.getAsync("x").get() }
                    assertTrue(failure.cause is IllegalStateException)
                    assertEquals(12, second.get("x"))
                }
        }
    }
}
