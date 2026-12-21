import io.github.balus13.cacheoncue.adaptive.*
import java.time.*
import java.util.UUID
import javax.sql.DataSource

private val layout =
    CycleLayout(
        "warehouse-v1",
        "stock",
        ZoneId.of("America/New_York"),
        YearMonth.of(2028, 3),
        setOf("east", "west"),
        4,
        "frozen-march-v1",
    )
private val guard = SourceGuard(TimingPolicy(101, hourlyBudget = 17))

/** Run this after connecting the deployment's own isolated PostgreSQL data source. */
suspend fun evaluateWarehouse(
    pool: DataSource,
    clock: Clock,
    forecasts: (Int) -> List<TimingRequest<String, String>>,
): CycleResult {
    val cycle = DistributedCycle(pool, layout, guard, push = true)
    cycle.initialize()
    val read = JournalEvent(UUID(0, 1), "item-42", layout.start.plusSeconds(3600))
    cycle.append("east", listOf(read))
    cycle.append("west", listOf(read))
    layout.writers.forEach { cycle.closeWriter(it, clock.instant()) }
    return cycle.runWorker(clock, forecasts)
}

fun main() {
    val policies = List(layout.shards) { layout.policy(guard.policy, it) }
    check(policies.sumOf { it.budget } == 101 && policies.sumOf { it.hourlyBudget } == 17)
    check(layout.shard("item-42") in policies.indices)
    check(Duration.between(layout.start, layout.end) == Duration.ofHours(743))
    println("PASS deterministic routing, bounded source budgets and local month boundaries")
}
