import io.github.balus13.cacheoncue.prediction.*
import java.lang.management.ManagementFactory
import java.time.*

fun main() {
    val month = YearMonth.of(2026, 3)
    val known = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant()
    val rows = List(3000) { i ->
        val period = month.minusMonths(1L + i % 3)
        val day = i % 28 + 1
        PrefetchOutcome(period.atDay(day), period.atDay(minOf(day + i % 5, 28)), known, 4)
    }
    val model = AdaptiveWindows(month, ZoneOffset.UTC, rows)
    val dates = (4..28).map(month::atDay)
    val samples = LongArray(100000)
    val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val id = Thread.currentThread().id
    repeat(7) { round ->
        var checksum = 0L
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
            samples.sort()
            println("TIMING $checksum ${samples[94999]} ${samples[98999]} ${bytes / samples.size}")
        }
    }
}
