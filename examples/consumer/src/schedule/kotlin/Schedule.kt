import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import io.github.balus13.cacheoncue.prediction.Estimate
import io.github.balus13.cacheoncue.scheduler.*
import java.nio.file.Files
import java.time.*
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val segment = Segment("warehouse", ZoneId.of("America/New_York"), "regular")
    val cutoff = Instant.parse("2027-03-01T00:00:00Z")
    val candidates =
        Candidates(segment, cutoff, Estimate.entries.associateWith { LocalDate.of(2027, 3, 15) })
    val decision = AdaptiveOptimizer().decide(candidates, Feedback(segment))
    val planner = BudgetPlanner<String, String, String>({ "warehouse" }, { "inventory" })
    val plan =
        planner
            .allocate(listOf(Request("item-1", decision)), mapOf("inventory" to 2), cutoff)
            .single()
    val jobs = plan.jobs.sortedBy { it.due }.map { Work("inventory", it) }
    check(jobs.map { it.job.tier } == listOf(Tier.BACKING, Tier.HOT))
    val rules = mapOf("inventory" to SourcePolicy(parallelism = 1))
    val directory = Files.createTempDirectory("cacheoncue-demo")
    var loads = 0
    try {
        for ((index, work) in jobs.withIndex()) {
            val time = Clock.fixed(work.job.due, ZoneOffset.UTC)
            CacheOnCue.create<String, Int> {
                    clock = time
                    source { ++loads }
                }
                .use { cache ->
                    val executor = cacheExecutor(route = { cache to it.job.key })
                    Scheduler(rules, executor, time, directory = directory).use { scheduler ->
                        check(scheduler.enqueue(jobs) == if (index == 0) 2 else 0)
                        check(scheduler.tick() == 1)
                        check(scheduler.metrics().succeeded == index + 1)
                        check(cache.get(work.job.key) == index + 1)
                    }
                }
        }
        check(loads == 2)
        println("PASS adaptive plan, two tier windows, one queue restart and two source calls")
    } finally {
        directory.toFile().deleteRecursively()
    }
}
