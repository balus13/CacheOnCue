import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import java.time.*
import kotlinx.coroutines.*

private class DemoClock(@Volatile var time: Instant) : Clock() {
    override fun instant() = time

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = fixed(time, zone)
}

fun main(): Unit = runBlocking {
    val clock = DemoClock(Instant.parse("2028-04-01T00:00:00Z"))
    val source = "inventory"
    val zone = ZoneOffset.UTC
    val journal = AccessJournal<Int>(source, zone, clock)
    val marked = CompletableDeferred<ProfileState>()
    val store =
        object : ProfileStore {
            @Volatile var last: ProfileState? = null

            override fun latest(source: String, zone: ZoneId) = last

            @Synchronized
            override fun advance(state: ProfileState): Boolean {
                if (last?.let { it.cycle >= state.cycle } == true) return false
                last = state
                return true
            }
        }
    val segment = Segment(source, zone, "regular")
    fun forecasts(month: YearMonth): List<TimingRequest<Int, String>> {
        val anchor = month.atDay(12).atTime(9, 0)
        val raw = anchor.minusMonths(1)
        val sample =
            TimingSample(
                raw,
                raw.minusDays(1).toInstant(zone),
                month.atDay(1).atStartOfDay().toInstant(zone),
                raw.toInstant(zone),
                true,
            )
        val history = TimingHistory(segment, (1..100).associate { it.toString() to sample })
        return List(100) { TimingRequest(it, anchor, history) }
    }
    val planner =
        AutomaticPlanner(
            journal,
            store,
            SourceGuard(TimingPolicy(100)),
            { source },
            ::forecasts,
            complete = { true },
            push = false,
            observer = DecisionObserver { state, _, _ -> marked.complete(state) },
        )
    journal.observe(CacheOnCue.create<Int, Int> { source(CacheDataSource { it }) }).use { cache ->
        clock.time = Instant.parse("2028-04-12T09:00:00Z")
        repeat(100) { check(cache.get(it) == it) }
    }
    clock.time = Instant.parse("2028-05-01T00:00:00Z")
    val watcher = planner.start(this) { throw it }
    try {
        check(withTimeout(5000) { marked.await() }.profile == PrefetchProfile.ECONOMY)
        check(planner.jobs(forecasts(YearMonth.of(2028, 5))).size == 100)
    } finally {
        watcher.cancelAndJoin()
    }
    println("PASS automatic recording, monthly selection and next-cycle admission")
}
