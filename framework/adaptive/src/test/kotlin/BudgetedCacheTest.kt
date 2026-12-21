package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Test

class BudgetedCacheTest {
    @Test
    fun multipleBatchesShareQuotaAndKeepDemandAvailable() = runBlocking {
        val now = Instant.EPOCH
        val time = Clock.fixed(now, ZoneOffset.UTC)
        val gate = DispatchBudget<String>("s", now, now.plusSeconds(7200), 2, 1) { "s" }
        var profile = PrefetchProfile.COVERAGE
        var calls = 0
        val cache =
            CacheOnCue.create<String, String> {
                clock = time
                source {
                    calls++
                    it
                }
            }
        cache.use {
            val first = BudgetedCache(cache, gate, profile, time) { profile }
            val other = BudgetedCache(cache, gate, profile, time) { profile }
            val job = Preparation("a", Tier.HOT, now, now.plusSeconds(10))
            check(first.prepare(job))
            check(!other.prepare(job.copy(key = "b")))
            check(other.metrics().admissions[Admission.HOUR_LIMIT] == 1L)
            profile = PrefetchProfile.ECONOMY
            check(!first.prepare(job.copy(key = "c")))
            check(first.metrics().admissions[Admission.DISABLED] == 1L)
            check(other.get("b") == "b" && calls == 2 && gate.used() == 1)
        }
    }
}
