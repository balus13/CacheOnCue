package io.github.balus13.cacheoncue

import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FreshnessTest {
    @Test
    fun exactNanosecondBoundariesAndCustomStore() = runBlocking {
        val now = Instant.ofEpochSecond(100, 100)
        var reads = 0
        var verified = now
        val store =
            object : CacheStorage<String, Int> {
                override fun read(key: String): Snapshot<Int> {
                    reads++
                    return Snapshot(1, verified)
                }

                override fun write(key: String, snapshot: Snapshot<Int>, tier: Tier) {}

                override fun remove(key: String) {}
            }
        CacheOnCue.create<String, Int> {
                clock = Clock.fixed(now, ZoneOffset.UTC)
                storage = store
                maxAge = Duration.ofNanos(201)
                source { 2 }
            }
            .use { cache ->
                val offsets = listOf(0L, 1L, 100L, 101L, 200L, 201L, 202L, 999999999L, -1L)
                offsets.forEach { delta ->
                    verified = now.minusNanos(delta)
                    assertEquals(if (delta in 0..201L) 1 else 2, cache.get("x"))
                }
                assertEquals(offsets.size, reads)
            }
    }

    @Test
    fun customReadsAreNeverBypassed() = runBlocking {
        var reads = 0
        val store =
            object : CacheStorage<String, Int> {
                override fun read(key: String) = Snapshot(++reads, Instant.EPOCH)

                override fun write(key: String, snapshot: Snapshot<Int>, tier: Tier) {}

                override fun remove(key: String) {}
            }
        CacheOnCue.create<String, Int> {
                storage = store
                maxAge = Duration.ofSeconds(Long.MAX_VALUE)
                source { error("Unexpected load") }
            }
            .use { cache -> repeat(8) { assertEquals(it + 1, cache.get("x")) } }
    }
}
