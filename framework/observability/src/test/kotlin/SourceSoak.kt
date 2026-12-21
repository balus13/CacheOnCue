package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.*
import java.io.File
import java.time.Duration
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

private class Timings {
    private var values = LongArray(8192)
    private var size = 0

    @Synchronized
    fun add(nanos: Long) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = nanos
    }

    fun row(): String {
        check(size > 0)
        values.sort(0, size)
        fun rank(perMille: Int) = values[((size.toLong() * perMille + 999) / 1000).toInt() - 1]
        return listOf(size, rank(500), rank(950), rank(990), rank(999), values[size - 1])
            .joinToString(",")
    }
}

private class SimulatedLink(val id: Int) {
    val loads = AtomicInteger()
    var impaired = false
    val cache =
        CacheOnCue.create<Int, Int> {
            storage = MemoryStorage(1024, 256)
            maxConcurrentLoads = 8
            maxAge = Duration.ofSeconds(60)
            refreshAfter = null
            source(
                CacheDataSource { key ->
                    loads.incrementAndGet()
                    delay(if (impaired) 80L else 2L * id)
                    key
                }
            )
        }
}

/** Closed-loop measurements. Each window drains all in-flight requests before switching phase. */
fun main(args: Array<String>): Unit = runBlocking {
    val file = File(args[0])
    val seconds = args[1].toInt()
    val windows = args[2].toInt()
    require(seconds in 1..30 && windows in 3..360 && windows % 3 == 0)
    file.parentFile.mkdirs()
    val links = (1..7).map(::SimulatedLink)
    try {
        file.bufferedWriter().use { out ->
            out.appendLine(
                "window,phase,source,delay_ms,calls,reads,p50_ns,p95_ns,p99_ns,p999_ns,max_ns,elapsed_ns,heap_bytes"
            )
            for (window in -1 until windows) {
                val phase =
                    when {
                        window < 0 -> "warmup"
                        window < windows / 3 -> "normal"
                        window < 2 * windows / 3 -> "slow"
                        else -> "recovery"
                    }
                links.forEach {
                    it.impaired = phase == "slow" && it.id == 7
                    it.loads.set(0)
                }
                val observations = links.map { Timings() }
                val start = System.nanoTime()
                val length = if (window < 0) 2_000_000_000L else seconds * 1_000_000_000L
                coroutineScope {
                    links.forEachIndexed { index, link ->
                        repeat(16) { worker ->
                            launch(Dispatchers.Default) {
                                val rng = Random(151000L + 1000 * window + link.id * 16 + worker)
                                while (System.nanoTime() - start < length) {
                                    val key =
                                        if (rng.nextInt(10) < 8) rng.nextInt(256)
                                        else 256 + rng.nextInt(3840)
                                    val before = System.nanoTime()
                                    val value = link.cache.get(key)
                                    observations[index].add(System.nanoTime() - before)
                                    check(value == key)
                                }
                            }
                        }
                    }
                }
                val elapsed = System.nanoTime() - start
                if (window < 0) continue
                val heap = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
                links.forEachIndexed { i, link ->
                    val ms = if (link.impaired) 80 else 2 * link.id
                    out.appendLine(
                        listOf(
                                window,
                                phase,
                                link.id,
                                ms,
                                link.loads.get(),
                                observations[i].row(),
                                elapsed,
                                heap,
                            )
                            .joinToString(",")
                    )
                }
                out.flush()
                println("PASS window $window $phase, seven links")
            }
        }
    } finally {
        links.forEach { it.cache.close() }
    }
}
