import io.github.balus13.cacheoncue.adaptive.*
import java.time.*

fun main() {
    val segment = Segment("warehouse", ZoneId.of("America/New_York"), "regular")
    val anchor = LocalDateTime.of(2028, 4, 12, 10, 0)
    val previous = anchor.minusMonths(1)
    val visit = previous.plusDays(2).atZone(segment.zone).toInstant()
    val cutoff = Instant.parse("2028-04-01T04:00:00Z")
    val history =
        TimingHistory(
            segment,
            List(12) { i ->
                    "cycle-$i" to
                        TimingSample(
                            anchor = previous,
                            issuedAt = Instant.parse("2028-03-01T05:00:00Z"),
                            finalizedAt = cutoff,
                            firstVisit = visit,
                            changesKnown = true,
                            lastChangeBeforeVisit = visit.minusSeconds(1800),
                        )
                }
                .toMap(),
        )
    val planner = PrefetchPlanner<Int, String, String>({ "warehouse" }, { "inventory" })
    val requests = List(3) { TimingRequest(it, anchor, history) }
    val plans = planner.plan(requests, mapOf("inventory" to TimingPolicy.coverage(2)), cutoff)
    check(plans.count { it.job != null } == 2)
    check(plans.last().reason == TimingReason.SOURCE_BUDGET)
    val first = plans.first()
    check(first.correction == Duration.ofDays(2))
    check(first.job!!.due == first.predictedVisit.minusSeconds(600))
    println("PASS shifted forecast, ten-minute lead and one deferral")
}
