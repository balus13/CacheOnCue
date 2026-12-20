package io.github.balus13.cacheoncue.billing

import example.cacheoncue.*
import io.github.balus13.cacheoncue.Tier
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class BillingTest {
    private val key = AccountKey("demo", "source", "user", "owner", 1)
    private val cutoff = Instant.parse("2027-02-25T00:00:00Z")
    private val payments =
        listOf("2026-11-05", "2026-12-06", "2027-01-07").map {
            val date = Instant.parse(it + "T12:00:00Z")
            Payment(key, it, date, date)
        }
    private val history = BillingHistory(payments, YearMonth.of(2027, 3), ZoneOffset.UTC)

    @Test
    fun windows() {
        val plan = BillingPlanner().plan(key, history, cutoff)
        assertEquals(listOf(Tier.BACKING, Tier.HOT), plan.map { it.tier })
        assertEquals(
            listOf("2027-03-03T01:00:00Z", "2027-03-05T01:00:00Z"),
            plan.map { it.due.toString() },
        )
        assertTrue(plan.all { Duration.between(it.due, it.deadline) == Duration.ofHours(4) })
    }

    @Test
    fun skipIneligibleAccounts() {
        val planner = BillingPlanner()
        assertTrue(planner.plan(key, history.copy(overdue = true), cutoff).isEmpty())
        assertTrue(planner.plan(key.copy(scopeId = "other"), history, cutoff).isEmpty())
        assertTrue(planner.plan(key, history.copy(events = payments.drop(1)), cutoff).isEmpty())
        assertTrue(BillingPlanner(Action.SKIP).plan(key, history, cutoff).isEmpty())
    }
}
