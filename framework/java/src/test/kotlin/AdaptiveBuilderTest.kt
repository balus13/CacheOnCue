package io.github.balus13.cacheoncue.jdk

import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class AdaptiveBuilderTest {
    @Test
    fun independentCachesProtectReusedKeysFromScans() {
        val calls = AtomicInteger()
        val builder = CacheOnCue.builder<Int, Int>()
            .adaptiveCapacity(8, 2)
            .source { calls.incrementAndGet() }
        builder.build().use { a ->
            builder.build().use { b ->
                repeat(4) { assertEquals(1, a.get(0)) }
                for (i in 1..100) a.get(i)
                assertEquals(1, a.get(0))
                assertEquals(102, b.get(0))
                a.invalidate(0)
                assertEquals(103, a.get(0))
            }
        }
    }
}
