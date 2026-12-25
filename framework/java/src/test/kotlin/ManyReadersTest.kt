package io.github.balus13.cacheoncue.jdk

import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ManyReadersTest {
    @Test(timeout = 30000)
    fun balancedReadsDoNotReload() {
        for (threads in listOf(8, 16, 32)) {
            val calls = AtomicInteger()
            val pool = Executors.newFixedThreadPool(threads)
            val start = CyclicBarrier(threads)
            val cache =
                CacheOnCue.builder<Int, Int>()
                    .stripedForReaders(4096, 512, threads)
                    .source {
                        calls.incrementAndGet()
                        it
                    }
                    .build()
            try {
                repeat(256) { cache.get(it) }
                val futures =
                    List(threads) { index ->
                        pool.submit {
                            start.await(5, TimeUnit.SECONDS)
                            repeat(4096) {
                                val key = (index * 17 + it) and 255
                                check(cache.get(key) == key)
                            }
                        }
                    }
                futures.forEach { it.get(8, TimeUnit.SECONDS) }
                assertEquals(256, calls.get())
            } finally {
                pool.shutdownNow()
                cache.close()
            }
        }
    }
}
