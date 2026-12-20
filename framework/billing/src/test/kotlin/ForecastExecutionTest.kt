package io.github.balus13.cacheoncue.billing

import example.cacheoncue.*
import io.github.balus13.cacheoncue.CacheOnCue
import io.github.balus13.cacheoncue.MemoryStorage
import io.github.balus13.cacheoncue.Tier
import java.time.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

class ForecastExecutionTest {
    @Test
    fun twoWindowsThenVisitAndPayment() = runTest {
        val key = AccountKey("demo", "region", "account", "owner", 1)
        val dates = listOf("2026-11-05", "2026-12-06", "2027-01-07")
        val history =
            BillingHistory(
                dates.map { date ->
                    val paid = Instant.parse(date + "T12:00:00Z")
                    Payment(key, date, paid, paid)
                },
                YearMonth.of(2027, 3),
                ZoneOffset.UTC,
            )
        val time =
            object : Clock() {
                var now = Instant.parse("2027-02-25T00:00:00Z")

                override fun instant() = now

                override fun getZone(): ZoneId = ZoneOffset.UTC

                override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
            }
        val jobs = BillingPlanner().plan(key, history, time.now)
        val store = MemoryStorage<AccountKey, BillingView>(4, 1)
        var calls = 0
        var amount = 100L
        CacheOnCue.create<AccountKey, BillingView> {
                clock = time
                storage = store
                dispatcher = StandardTestDispatcher(testScheduler)
                refreshAfter = null
                source {
                    calls++
                    BillingView(amount, "RUB", listOf("internet"), listOf("basic"))
                }
            }
            .use { cache ->
                time.now = jobs.first().due
                assertTrue(cache.prepare(jobs.first()))
                assertEquals(Tier.BACKING, store.tierOf(key))
                amount = 120
                time.now = jobs.last().due
                assertTrue(cache.prepare(jobs.last()))
                assertEquals(Tier.HOT, store.tierOf(key))
                time.now = Instant.parse("2027-03-06T08:00:00Z")
                assertEquals(120L, cache.get(key).minor)
                assertEquals(2, calls)
                amount = 0
                cache.invalidate(key)
                assertEquals(0L, cache.get(key).minor)
                assertEquals(3, calls)
            }
    }
}
