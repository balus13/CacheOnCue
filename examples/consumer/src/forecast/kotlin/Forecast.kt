import example.cacheoncue.AccountKey
import example.cacheoncue.Payment
import io.github.balus13.cacheoncue.billing.*
import io.github.balus13.cacheoncue.cohorts.*
import io.github.balus13.cacheoncue.prediction.*
import java.time.*

fun main() {
    val cutoff = Instant.parse("2027-02-25T00:00:00Z")
    val cohorts = CohortIndex(::billingPartition)
    val demand = BillingDemand(MonthlyPredictor(Estimate.MEDIAN))
    for (id in 1..2) {
        val key = AccountKey("demo", "B1", "account-$id", "owner", 1)
        val payments =
            listOf("2026-11-05", "2026-12-06", "2027-01-07").map {
                val time = Instant.parse(it + "T12:00:00Z")
                Payment(key, it, time, time)
            }
        val history = BillingHistory(payments, YearMonth.of(2027, 3), ZoneOffset.UTC)
        cohorts.update(key, cutoff, demand.forecast(key, history, cutoff))
    }
    check(cohorts.groupCount == 1 && cohorts.memberCount == 2)
    cohorts.forEachBatch(128) { batch ->
        val jobs = PreparationWindows().plan(batch, cutoff).toList()
        check(jobs.size == 4)
        println(
            "PASS ${batch.members.size} accounts, ${batch.cohort.date}, ${jobs.size} preparations"
        )
    }
}
