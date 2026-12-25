package io.github.balus13.cacheoncue.jdk

import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class StripeIsolationTest {
    private class Key(val id: Int, val onCompare: () -> Unit = {}) {
        override fun hashCode() = id

        override fun equals(other: Any?): Boolean {
            onCompare()
            return other is Key && id == other.id
        }
    }

    @Test(timeout = 15000)
    fun stalledComparisonDoesNotBlockAnotherStripe() {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val cache = CacheOnCue.builder<Key, Int>().stripedCapacity(8, 2, 2).source { it.id }.build()
        try {
            cache.get(Key(0))
            cache.get(Key(1))
            val stalled =
                pool.submit<Int> {
                    cache.get(
                        Key(0) {
                            entered.countDown()
                            check(resume.await(10, TimeUnit.SECONDS))
                        }
                    )
                }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(1, pool.submit<Int> { cache.get(Key(1)) }.get(3, TimeUnit.SECONDS))
            resume.countDown()
            assertEquals(0, stalled.get(3, TimeUnit.SECONDS))
        } finally {
            resume.countDown()
            pool.shutdownNow()
            cache.close()
        }
    }
}
