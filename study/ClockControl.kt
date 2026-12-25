import io.github.balus13.cacheoncue.CacheOnCue
import java.time.*
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val timer =
        object : Clock() {
            var now = Instant.EPOCH

            override fun instant() = now

            override fun getZone() = ZoneOffset.UTC

            override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
        }
    var loads = 0
    CacheOnCue.create<String, Int> {
            clock = timer
            refreshAfter = null
            maxAge = Duration.ofSeconds(60)
            source { ++loads }
        }
        .use { cache ->
            suspend fun read(at: Instant, count: Int) {
                timer.now = at
                check(cache.read("key").value == count && loads == count)
            }
            val end = Instant.EPOCH.plusSeconds(60)
            read(Instant.EPOCH, 1)
            read(end, 1)
            read(end.plusNanos(1), 2)
            read(end, 3)
            read(end, 3)
            cache.invalidate("key")
            read(end, 4)
            println("PASS inclusive TTL, expiry, reversal and invalidation")
        }
}
