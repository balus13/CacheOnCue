import io.github.balus13.cacheoncue.adaptive.*
import io.github.balus13.cacheoncue.prediction.Estimate
import java.time.*

fun main() {
    val group = Segment("warehouse", ZoneOffset.UTC, "regular")
    val feedback = Feedback(group)
    val optimizer = AdaptiveOptimizer()
    fun planningRound(month: Int): Decision<String> {
        val target = YearMonth.of(2027, month)
        val cutoff = target.atDay(1).atStartOfDay(group.zone).toInstant()
        val dates =
            mapOf(
                Estimate.MEAN to target.atDay(12),
                Estimate.MEDIAN to target.atDay(10),
                Estimate.RECENCY to target.atDay(11),
            )
        return optimizer.decide(Candidates(group, cutoff, dates), feedback)
    }

    val january = planningRound(1)
    val visit = Instant.parse("2027-01-10T12:00:00Z")
    repeat(8) { i -> feedback.record("cycle-$i", january, visit, visit) }
    val february = planningRound(2)
    check(february.method == Estimate.MEDIAN)
    val requests = List(8) { Request(it, february) }
    val planner = BudgetPlanner<Int, String, String>({ "warehouse" }, { "inventory" })
    val plans = planner.allocate(requests, mapOf("inventory" to 6), february.candidates.issuedAt)
    check(plans.sumOf { it.jobs.size } == 6)
    check(plans.count { it.reason == AllocationReason.QUOTA } == 2)
    println("PASS ${january.method} to ${february.method}, six preparations and two deferrals")
}
