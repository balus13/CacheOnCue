package io.github.balus13.cacheoncue.adaptive

import java.time.*

class PlanningRegressionTest {
    @org.junit.Test
    fun trafficAndBoundary() {
        val now = Instant.parse("2028-05-01T00:00:00Z")
        val before = LocalDateTime.of(2028, 4, 16, 0, 0)
        val seg = Segment("west", ZoneOffset.UTC, "regular")
        val sample =
            TimingSample(
                before,
                now.minusSeconds(30L * 86400),
                now,
                before.toInstant(ZoneOffset.UTC),
                true,
            )
        val history = TimingHistory(seg, (1..20).associate { it.toString() to sample })
        val trial =
            TrialPair("west", now, 100, ProfileOutcome(65, 0, 101), ProfileOutcome(95, 0, 111))
        val guard = SourceGuard(TimingPolicy(1, hourlyBudget = 1))
        val planner = GuardedPlanner<String>(HistoryReader { _, _, _, _ -> history }) { "west" }
        val requests = listOf(GuardedRequest("a", before.plusMonths(1), seg))
        val off = planner.planWithinTraffic(requests, guard, now, trial, 100)
        check(off.selection.profile == PrefetchProfile.DEMAND && off.jobs.isEmpty())
        val limited = planner.planWithinTraffic(requests, guard, now, trial, 100, 1000)
        check(limited.selection.profile == PrefetchProfile.ECONOMY && limited.jobs.size == 1)
        check(planner.planWithinTraffic(requests, guard, now, trial, null).jobs.isEmpty())
        val shifted =
            TimingHistory(
                seg,
                (1..20).associate {
                    it.toString() to
                        sample.copy(firstVisit = sample.firstVisit?.plusSeconds(172800))
                },
            )
        val batch =
            List(320) {
                TimingRequest(
                    it,
                    LocalDateTime.of(2028, 5, 31, 12, 0).plusSeconds((it % 270).toLong()),
                    shifted,
                )
            }
        val fits = PrefetchPlanner<Int, String, String>({ "west" }, { it })
        val rules = mapOf("west" to TimingPolicy(320))
        val result = fits.plan(batch, rules, now)
        for ((i, r) in batch.withIndex()) {
            val expected = fits.plan(listOf(r), rules, now).single()
            check(
                result[i].job == expected.job &&
                    result[i].score == expected.score &&
                    result[i].correction == expected.correction
            )
        }
    }
}
