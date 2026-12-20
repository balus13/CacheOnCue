package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.cohorts.PreparationWindow
import java.time.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AllocationTest {
    private val planner = BudgetPlanner<Int, String, String>({ "tenant" }, { "B1" })
    private val engine = AdaptiveOptimizer()
    private val cold = engine.decide(candidates(2), Feedback(segment))

    @Test
    fun quotaSpansAllMembersAndPreventsDuplicates() {
        val requests = List(4) { Request(it, cold) }
        val result = planner.allocate(requests, mapOf("B1" to 3), next)
        assertEquals(listOf(1, 1, 1, 0), result.map { it.jobs.size })
        assertEquals(AllocationReason.QUOTA, result.last().reason)
        assertEquals(AllocationReason.PARTIAL, result.first().reason)
        assertThrows(IllegalArgumentException::class.java) {
            planner.allocate(requests + requests.first(), emptyMap(), next)
        }
    }

    @Test
    fun initialPlanKeepsDefaultWindows() {
        val jobs = planner.allocate(listOf(Request(1, cold)), mapOf("B1" to 2), next).single().jobs
        assertEquals(listOf(Tier.BACKING, Tier.HOT), jobs.map { it.tier })
        assertEquals(listOf(9, 11), jobs.map { it.due.atZone(ZoneOffset.UTC).dayOfMonth })
        assertEquals(0, cold.explanation.knownOutcomes)
    }

    @Test
    fun sourceIsolation() {
        fun req(k: String): Request<String, String> {
            val s = segment.copy(partition = k)
            return Request(k, engine.decide(candidates(2, s = s), Feedback(s)))
        }
        val plan = BudgetPlanner<String, String, String>({ it }, { it.take(1) })
        val requests = listOf(req("Aa"), req("Ab"), req("Bb"), req("Cc"))
        val result = plan.allocate(requests, mapOf("A" to 1, "B" to 2), next)
        assertEquals(listOf(1, 0, 2, 0), result.map { it.jobs.size })
        assertThrows(IllegalArgumentException::class.java) {
            plan.allocate(listOf(Request("other", cold)), mapOf("B" to 2), next)
        }
    }

    @Test
    fun noVisitsAndElapsedWindows() {
        val empty = engine.decide(candidates(2, at = end), training(List(9) { null }))
        val zero = planner.allocate(listOf(Request(1, empty)), mapOf("B1" to 2), end).single()
        assertEquals(AllocationReason.LOW_VALUE, zero.reason)
        assertTrue(zero.jobs.isEmpty())
        val past =
            planner
                .allocate(
                    listOf(Request(1, cold)),
                    mapOf("B1" to 2),
                    Instant.parse("2027-03-01T00:00:00Z"),
                )
                .single()
        assertEquals(AllocationReason.NO_WINDOW, past.reason)
    }

    @Test
    fun changesHotLeadFromObservedBias() {
        val decision =
            AdaptiveOptimizer(Policy(maxAdjustmentDays = 0))
                .decide(candidates(2), training(List(8) { 8 }))
        val result = planner.allocate(listOf(Request(1, decision)), mapOf("B1" to 2), next).single()
        assertEquals(2, result.selected.slots.single().window.daysBefore)
        assertEquals(Tier.HOT, result.jobs.single().tier)
    }

    @Test
    fun budgetOptimumMatchesExhaustiveSearch() {
        val decisions =
            listOf(
                cold,
                engine.decide(candidates(2), training(List(8) { 10 })),
                engine.decide(candidates(2), training(listOf(9, 10, 11, 12, 13, 14))),
                engine.decide(candidates(2, at = end), training(listOf(9, null, null, 15, 10, 12))),
            )
        val requests = decisions.mapIndexed { i, d -> Request(i, d) }
        for (budget in 0..8) {
            val result = planner.allocate(requests, mapOf("B1" to budget), end)
            fun best(i: Int, left: Int): Double {
                if (i == result.size) {
                    return 0.0
                }
                return result[i]
                    .options
                    .filter { it.slots.size <= left }
                    .maxOf { it.netValue + best(i + 1, left - it.slots.size) }
            }
            assertEquals(best(0, budget), result.sumOf { it.selected.netValue }, 1e-8)
            assertTrue(result.sumOf { it.jobs.size } <= budget)
        }
    }

    @Test
    fun customWindowCanExecuteOnTheRuntime() = runTest {
        val plan =
            BudgetPlanner<Int, String, String>(
                { "tenant" },
                { "B1" },
                listOf(PreparationWindow(2, Tier.HOT)),
            )
        val job =
            plan.allocate(listOf(Request(1, cold)), mapOf("B1" to 1), next).single().jobs.single()
        var loads = 0
        CacheOnCue.create<Int, Int> {
                clock = Clock.fixed(job.due, ZoneOffset.UTC)
                source { ++loads }
            }
            .use { cache ->
                assertTrue(cache.prepare(job))
                assertEquals(1, cache.get(1))
                assertEquals(1, loads)
            }
    }

    @Test
    fun compareAgainstAllWindowPairsAndSkips() {
        val rng = java.util.Random(20261220L)
        repeat(40) {
            val histories =
                List(3) { List(12) { if (rng.nextInt(5) == 0) null else 8 + rng.nextInt(8) } }
            val engine = AdaptiveOptimizer(Policy(maxAdjustmentDays = 0, recentVisits = 12))
            val requests =
                histories.mapIndexed { i, days ->
                    Request(i, engine.decide(candidates(2, at = end), training(days)))
                }
            // Score all 13 raw choices directly using calendar-day ages.
            fun rewards(i: Int): List<Pair<Int, Double>> {
                val date = requests[i].decision.date.dayOfMonth
                val choices = mutableListOf<Pair<Int, Double>>()
                for (early in listOf(0, 2, 3, 4)) {
                    for (hot in 0..3) {
                        if (early > 0 && early <= hot) {
                            continue
                        }
                        val cost = (if (early > 0) 1 else 0) + (if (hot > 0) 1 else 0)
                        val value =
                            histories[i]
                                .map { day ->
                                    when {
                                        day == null -> 0
                                        hot > 0 && day in (date - hot)..(date - hot + 2) -> 100
                                        hot > 0 && day == date - hot + 3 -> 65
                                        early > 0 && day in (date - early)..(date - early + 3) -> 65
                                        else -> 0
                                    }
                                }
                                .average()
                        choices.add(cost to value - 10 * cost)
                    }
                }
                return choices
            }
            val options = requests.indices.map { rewards(it) }
            for (budget in 0..6) {
                var best = 0.0
                for (a in options[0]) {
                    for (b in options[1]) {
                        for (c in options[2]) {
                            if (a.first + b.first + c.first <= budget) {
                                best = maxOf(best, a.second + b.second + c.second)
                            }
                        }
                    }
                }
                val plan = planner.allocate(requests, mapOf("B1" to budget), end)
                assertEquals(best, plan.sumOf { it.selected.netValue }, 1e-8)
            }
        }
    }
}
