import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import java.time.*
import kotlinx.coroutines.runBlocking

private class DemoClock(var now: Instant) : Clock() {
    override fun getZone() = ZoneOffset.UTC

    override fun instant() = now

    override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
}

fun main() = runBlocking {
    val start = Instant.parse("2028-05-01T00:00:00Z")
    val time = DemoClock(start)
    val group = Segment("west", ZoneOffset.UTC, "monthly")
    val anchor = LocalDateTime.of(2028, 4, 15, 12, 0)
    val row =
        TimingSample(
            anchor,
            start.minusSeconds(30L * 86400),
            start,
            anchor.toInstant(ZoneOffset.UTC),
            true,
        )
    val history = TimingHistory(group, List(20) { it.toString() to row }.toMap())
    val reader = HistoryReader { _, _, _, _ -> history }
    val budget =
        DispatchBudget<String>("west", start, start.plusSeconds(31L * 86400), 100, 1) { "west" }
    val trial =
        TrialPair("west", start, 100, ProfileOutcome(65, 0, 101), ProfileOutcome(95, 0, 111))
    var calls = 0
    CacheOnCue.create<String, Int> {
            clock = time
            source { ++calls }
        }
        .use { cache ->
            val plan =
                cacheOnCue(cache) {
                    clock = time
                    prediction(reader, SourceGuard(TimingPolicy(100))) { "west" }
                    traffic(budget, extraBasisPoints = 500) { PrefetchProfile.ECONOMY }
                }
            fun batch(key: String) =
                plan.plan(listOf(GuardedRequest(key, anchor.plusMonths(1), group)), trial, 100)
            val first = batch("a")
            val second = batch("b")
            check(first.batch.selection.profile == PrefetchProfile.ECONOMY)
            val job = first.batch.jobs.single()
            time.now = job.due
            check(first.prepare(job))
            check(!second.prepare(second.batch.jobs.single()))
            check(second.metrics().admissions[Admission.HOUR_LIMIT] == 1L)
            check(cache.get("a") == 1 && calls == 1)
            check(cache.get("b") == 2 && calls == 2)
            println("PASS one shared allowance, two batches and demand fallback")
        }
}
