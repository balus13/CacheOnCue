package io.github.balus13.cacheoncue.billing

import example.cacheoncue.AccountKey
import example.cacheoncue.Payment
import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.cohorts.*
import io.github.balus13.cacheoncue.prediction.*
import java.time.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class BillingDemandTest {
    private val key = AccountKey("private-tenant", "source", "private-account", "personal", 1)
    private val cutoff = Instant.parse("2027-02-25T00:00:00Z")
    private val events =
        listOf("2026-11-05", "2026-12-06", "2027-01-07").map {
            val time = Instant.parse(it + "T12:00:00Z")
            Payment(key, it, time, time)
        }
    private val history = BillingHistory(events, YearMonth.of(2027, 3), ZoneOffset.UTC)
    private val demand = BillingDemand()

    private fun index() = CohortIndex(::billingPartition)

    @Test
    fun defaultWindowsMatchReference() {
        val cohorts = index()
        cohorts.update(key, cutoff, demand.forecast(key, history, cutoff))
        val jobs = mutableListOf<Preparation<AccountKey>>()
        cohorts.forEachBatch(32) { jobs.addAll(PreparationWindows().plan(it, cutoff)) }
        assertEquals(BillingPlanner().plan(key, history, cutoff), jobs)
    }

    @Test
    fun noCrossScopeOrCrossSourceMixing() {
        val cohorts = index()
        val keys =
            listOf(
                key,
                key.copy(accountId = "second"),
                key.copy(scopeId = "admin"),
                key.copy(tenantId = "other"),
                key.copy(billingId = "regional"),
                key.copy(schemaVersion = 2),
            )
        for (k in keys) {
            val input = history.copy(events = events.map { it.copy(key = k) })
            cohorts.update(k, cutoff, demand.forecast(k, input, cutoff))
        }
        assertEquals(5, cohorts.groupCount)
        assertEquals(6, cohorts.memberCount)
        cohorts.forEachBatch(50) {
            assertTrue(it.members.all { k -> billingPartition(k) == it.cohort.partition })
            assertFalse(it.toString().contains("private"))
        }
    }

    @Test
    fun actualVisitsDriveBandsAndAreTimeFiltered() {
        val visits = events.map { Visit(key, it.id, it.paid.minusSeconds(18000), it.known) }
        val prediction = demand.forecast(key, history, cutoff, visits) as Prediction.Expected
        assertEquals(VisitBand(4, 8), prediction.band)
        val unknown = Visit(key, "v", events[0].paid, cutoff.plusSeconds(1))
        val partial =
            demand.forecast(key, history, cutoff, visits.drop(1) + unknown) as Prediction.Expected
        assertNull(partial.band)
    }

    @Test
    fun batchFeedsTheRuntime() = runTest {
        val store = MemoryStorage<AccountKey, Int>()
        val cohorts = index()
        cohorts.update(key, cutoff, demand.forecast(key, history, cutoff))
        val plans = mutableListOf<Preparation<AccountKey>>()
        cohorts.forEachBatch(8) { plans.addAll(PreparationWindows().plan(it, cutoff)) }
        var calls = 0
        CacheOnCue.create<AccountKey, Int> {
                clock = Clock.fixed(plans.last().due, ZoneOffset.UTC)
                storage = store
                source { ++calls }
            }
            .use { cache ->
                assertFalse(cache.prepare(plans.first()))
                assertTrue(cache.prepare(plans.last()))
                assertEquals(Tier.HOT, store.tierOf(key))
                assertEquals(1, cache.get(key))
                assertEquals(1, calls)
            }
    }
}
