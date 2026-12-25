package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.CacheOnCue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Test

class RecoveryBurstTest {
    @Test
    fun missedPushAndConcurrentRepairs() = runBlocking {
        val version = AtomicInteger(1)
        val calls = AtomicInteger()
        var barrier = CompletableDeferred<Unit>()
        CacheOnCue.create<String, Revisioned<Int>> {
                source {
                    calls.incrementAndGet()
                    val v = version.get()
                    if (v != 1) barrier.await()
                    Revisioned(v, v.toLong())
                }
            }
            .use { cache ->
                val reads = ConfirmedReads(cache) { version.get().toLong() }
                check(reads.get("account") == 1)
                withTimeout(15000) {
                    repeat(20) { wave ->
                        barrier = CompletableDeferred()
                        val expected = version.addAndGet(3)
                        // Start each reader through its first suspension, before releasing the
                        // origin.
                        val results =
                            List(128) {
                                async(start = CoroutineStart.UNDISPATCHED) { reads.get("account") }
                            }
                        barrier.complete(Unit)
                        check(results.awaitAll().all { it == expected })
                        check(calls.get() == wave + 2)
                    }
                }
            }
    }

    @Test
    fun coldRecoveryBoundsOriginConcurrency() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val calls = AtomicInteger()
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        CacheOnCue.create<Int, Int> {
                maxConcurrentLoads = 4
                maxPendingKeys = 64
                source { key ->
                    calls.incrementAndGet()
                    val n = active.incrementAndGet()
                    try {
                        peak.accumulateAndGet(n, ::maxOf)
                        if (n == 4) arrived.complete(Unit)
                        release.await()
                        key
                    } finally {
                        active.decrementAndGet()
                    }
                }
            }
            .use { cache ->
                withTimeout(15000) {
                    val requests =
                        List(1024) { i ->
                            async(start = CoroutineStart.UNDISPATCHED) { cache.get(i % 64) }
                        }
                    arrived.await()
                    check(calls.get() == 4)
                    release.complete(Unit)
                    requests.awaitAll().forEachIndexed { i, value -> check(value == i % 64) }
                    check(peak.get() == 4 && active.get() == 0 && calls.get() == 64)
                }
            }
    }
}
