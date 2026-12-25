import io.github.balus13.cacheoncue.prediction.*
import java.lang.management.ManagementFactory
import java.time.*

fun main() {
    val month = YearMonth.of(2026, 3)
    val known = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant()
    val rows =
        List(3000) { i ->
            val period = month.minusMonths(1L + i % 3)
            val day = i % 28 + 1
            PrefetchOutcome(period.atDay(day), period.atDay(minOf(day + i % 5, 28)), known, 4)
        }
    val model = AdaptiveWindows(month, ZoneOffset.UTC, rows)
    val dates = (4..28).map(month::atDay)
    val samples = LongArray(100000)
    val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val id = Thread.currentThread().id
    val profile = System.getenv("PROFILE_GC") == "yes"
    val collectors = ManagementFactory.getGarbageCollectorMXBeans()
    fun collections() = collectors.sumOf { it.collectionCount.also { n -> check(n >= 0) } }
    val compiler = ManagementFactory.getCompilationMXBean()
    repeat(if (profile) 44 else 7) { round ->
        var checksum = 0L
        val before = if (profile) collections() else 0L
        val jit = if (profile) compiler.totalCompilationTime else 0L
        val start = bean.getThreadAllocatedBytes(id)
        for (i in samples.indices) {
            val date = dates[i % dates.size]
            val t = System.nanoTime()
            val result = model.activityCenter(date, date, 4)
            samples[i] = System.nanoTime() - t
            checksum += result.dayOfMonth
        }
        val bytes = bean.getThreadAllocatedBytes(id) - start
        if (round >= 4) {
            val delta = if (profile) collections() - before else 0L
            val compiled = if (profile) compiler.totalCompilationTime - jit else 0L
            samples.sort()
            if (profile) {
                check(checksum == 1764000L)
                println(
                    "GC_SAMPLE $round $delta $compiled ${samples[94999]} ${samples[98999]} ${samples.last()} ${bytes / samples.size}"
                )
            }
            println("TIMING $checksum ${samples[94999]} ${samples[98999]} ${bytes / samples.size}")
        }
    }
}
