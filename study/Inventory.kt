import io.github.balus13.cacheoncue.CacheOnCue
import java.io.File
import java.time.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

fun main() = runBlocking {
    if (System.getenv("RETENTION") == "yes") {
        CacheOnCue.create<String, ByteArray> {
                storage = io.github.balus13.cacheoncue.MemoryStorage(32, 8)
                source { ByteArray(16384) }
            }
            .use { cache ->
                repeat(6) { batch ->
                    repeat(1024) { id ->
                        val key = "$batch-$id"
                        check(cache.get(key).size == 16384)
                        if (id % 4 == 0) cache.invalidate(key)
                    }
                    System.gc()
                    delay(50)
                    val rt = Runtime.getRuntime()
                    println("HEAP Kotlin $batch ${rt.totalMemory()-rt.freeMemory()}")
                }
            }
        return@runBlocking
    }
    if (System.getenv("SHARED_TEST") == "yes") {
        val count = AtomicInteger()
        CacheOnCue.create<String, Int> {
                maxAge = Duration.ofSeconds(60)
                refreshAfter = null
                source {
                    val generation = count.incrementAndGet()
                    delay(5)
                    if (generation == 1) error("offline")
                    generation
                }
            }
            .use { cache ->
                check(runCatching { cache.get("x") }.isFailure)
                for (generation in 2..21) {
                    if (generation > 2) cache.invalidate("x")
                    val results = List(128) { async { cache.get("x") } }.awaitAll()
                    check(results.all { it == generation } && count.get() == generation)
                }
            }
        println("SHARED Kotlin 21")
        return@runBlocking
    }
    if (System.getenv("LOAD_TEST") == "yes") {
        val fixed = System.getenv("FIXED_CLOCK") == "yes"
        val timer = if (fixed) Clock.fixed(Instant.EPOCH, ZoneOffset.UTC) else Clock.systemUTC()
        println("CLOCK fixed=$fixed")
        val levels =
            if (System.getenv("WIDE") == "yes") listOf(128, 256, 512, 1024)
            else listOf(1, 8, 32, 64)
        for (n in levels) {
            val calls = AtomicInteger()
            val times = LongArray(500 * n)
            val counts = java.util.concurrent.atomic.AtomicIntegerArray(n)
            val previous = java.util.concurrent.atomic.AtomicLongArray(n)
            val unexpected = java.util.concurrent.atomic.AtomicReference<String?>()
            CacheOnCue.create<String, String> {
                    clock = timer
                    maxAge = Duration.ofSeconds(60)
                    refreshAfter = null
                    source { key ->
                        calls.incrementAndGet()
                        counts.incrementAndGet(key.toInt())
                        delay(2)
                        key
                    }
                }
                .use { cache ->
                    val start = System.nanoTime()
                    coroutineScope {
                        repeat(n) { id ->
                            launch(Dispatchers.Default) {
                                val key = id.toString()
                                var verified: Instant? = null
                                repeat(500) { i ->
                                    val t = System.nanoTime()
                                    if (i % 10 == 0) cache.invalidate(key)
                                    val before = timer.instant()
                                    val hit = cache.read(key)
                                    check(hit.value == key)
                                    val end = System.nanoTime()
                                    times[id * 500 + i] = end - t
                                    val expected = i / 10 + 1
                                    val prior = verified
                                    if (i % 10 != 0 && prior != null && prior != hit.verifiedAt) {
                                        val reason =
                                            when {
                                                before < prior -> "clock-reversal"
                                                before > prior.plusSeconds(60) -> "expired"
                                                else -> "reloaded"
                                            }
                                        unexpected.compareAndSet(
                                            null,
                                            "$reason key=$id read=$i prior=$prior before=$before hit=${hit.verifiedAt}",
                                        )
                                    }
                                    val actual = counts.get(id)
                                    val last = previous.getAndSet(id, end)
                                    if (actual != expected) {
                                        unexpected.compareAndSet(
                                            null,
                                            "key=$id read=$i expected=$expected actual=$actual gapNs=${t-last} durationNs=${end-t} " +
                                                "previousVerified=$verified before=$before verified=${hit.verifiedAt} after=${timer.instant()}",
                                        )
                                    }
                                    verified = hit.verifiedAt
                                }
                            }
                        }
                    }
                    val elapsed = System.nanoTime() - start
                    times.sort()
                    check(calls.get() == n * 50 && unexpected.get() == null) {
                        "workers=$n expected=${n*50} actual=${calls.get()} elapsedNs=$elapsed first=${unexpected.get()}"
                    }
                    println(
                        "LOAD Kotlin $n $calls $elapsed ${times[n*250-1]} ${times[n*475-1]} ${times[n*495-1]}"
                    )
                }
        }
        return@runBlocking
    }
    val timer =
        object : Clock() {
            var now = Instant.EPOCH

            override fun getZone(): ZoneId = ZoneOffset.UTC

            override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)

            override fun instant(): Instant = now
        }
    val calls = AtomicInteger()
    CacheOnCue.create<String, Int> {
            clock = timer
            maxAge = Duration.ofSeconds(60)
            refreshAfter = null
            source { calls.incrementAndGet() }
        }
        .use { cache ->
            for (row in File(System.getenv("TRACE")).readLines().drop(1)) {
                val (_, sec, op, expected) = row.split(',')
                timer.now = Instant.ofEpochSecond(sec.toLong())
                if (op == "INVALIDATE_READ") cache.invalidate("x")
                val value = if (op == "REFRESH") cache.refresh("x").value else cache.get("x")
                check(value == calls.get() && value == expected.toInt())
            }
            println("TRACE Kotlin $calls")
            if (System.getenv("TRACE_ONLY") == "yes") return@runBlocking
            for ((mode, n) in listOf(100000, 1000, 1000, 10000).withIndex()) repeat(9) { r ->
                val before = calls.get()
                val start = System.nanoTime()
                repeat(n) { i ->
                    if (mode == 2 || (mode == 3 && i % 100 == 0)) cache.invalidate("x")
                    val value = if (mode == 1) cache.refresh("x").value else cache.get("x")
                    check(value == calls.get())
                }
                val ns = System.nanoTime() - start
                check(calls.get() - before == listOf(0, n, n, 100)[mode])
                if (r >= 2) println("BENCH Kotlin $mode $n $ns")
            }
        }
}
