package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import io.github.balus13.cacheoncue.prediction.Estimate
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.io.File
import java.time.*
import java.util.Random
import kotlinx.coroutines.*

private class TrialClock : Clock() {
    var at = Instant.EPOCH

    override fun instant() = at

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(at, zone)
}

private enum class Pattern {
    STABLE,
    LATER,
    EARLIER,
    VOLATILE,
}

private enum class Arm {
    DEMAND,
    V08,
    ECONOMY,
    COVERAGE,
}

private data class Tick(
    val time: Instant,
    val key: Int,
    val change: Boolean = false,
    val opening: Boolean = false,
    val job: Preparation<Int>? = null,
)

private data class Trial(
    val ticks: List<Tick>,
    val baseline: List<Tick>,
    val optimized: List<Tick>,
    val coverage: List<Tick>,
)

private fun generateTrial(seed: Long, pattern: Pattern, push: Boolean): Trial {
    val rng = Random(seed)
    val zone = ZoneOffset.UTC
    val payments = List(336) { i -> List(12) { 10 + i % 8 + rng.nextInt(3) - 1 }.toMutableList() }
    fun segment(i: Int) = Segment(i % 7, zone, "band-${i/112}")
    val groups = payments.indices.map(::segment).distinct()
    val feedback = groups.associateWith { Feedback(it) }
    val logs = groups.associateWith { mutableMapOf<String, TimingSample>() }
    val base = BudgetPlanner<Int, Int, Int>({ it % 7 }, { it })
    val optimizer = AdaptiveOptimizer()
    val planner = PrefetchPlanner<Int, Int, Int>({ it % 7 }, { it })
    val caps = (0..6).associateWith { 48 }
    val policies =
        caps.mapValues { (id, cap) -> TimingPolicy(cap, minimumValue = 0.31 + id * 0.015) }
    val ticks = mutableListOf<Tick>()
    val old = mutableListOf<Tick>()
    val new = mutableListOf<Tick>()
    val coverage = mutableListOf<Tick>()
    repeat(12) { round ->
        val month = YearMonth.of(2028, 1).plusMonths(round.toLong())
        val start = month.atDay(1).atStartOfDay().toInstant(zone)
        val end = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(zone)
        val requests =
            payments.mapIndexed { key, days ->
                val group = segment(key)
                val candidates =
                    Candidates(
                        group,
                        start,
                        Estimate.entries.associateWith {
                            month.atDay(it.estimate(days.takeLast(3)))
                        },
                    )
                Request(key, optimizer.decide(candidates, feedback.getValue(group)))
            }
        val histories = logs.mapValues { (group, entries) -> TimingHistory(group, entries) }
        val timing =
            requests.map { request ->
                val key = request.key
                val raw = request.decision.candidates.dates.getValue(Estimate.MEAN)
                TimingRequest(
                    key,
                    raw.atTime(9 + key / 112 * 4, 0),
                    histories.getValue(segment(key)),
                )
            }
        // Freeze both sets of jobs before generating any outcome for this month.
        val oldJobs = base.allocate(requests, caps, start).flatMap { it.jobs }
        val newJobs = planner.plan(timing, policies, start).mapNotNull { it.job }
        val fastJobs =
            planner
                .plan(timing, caps.mapValues { TimingPolicy.coverage(it.value) }, start)
                .mapNotNull { it.job }
        if (round >= 3) {
            fastJobs.forEach { coverage.add(Tick(it.due, it.key, job = it)) }
            oldJobs.forEach { old.add(Tick(it.due, it.key, job = it)) }
            newJobs.forEach { new.add(Tick(it.due, it.key, job = it)) }
        }
        for ((key, days) in payments.withIndex()) {
            val group = segment(key)
            val band = key / 112
            val day = 10 + key % 8 + rng.nextInt(3) - 1
            days.add(day)
            val shift =
                when {
                    round < 7 -> 0
                    pattern == Pattern.LATER -> 3
                    pattern == Pattern.EARLIER -> -3
                    pattern == Pattern.VOLATILE -> rng.nextInt(7) - 3
                    else -> 0
                }
            val hour = 9 + band * 4
            val candidate =
                month
                    .atDay(day + shift)
                    .atTime(hour, 0)
                    .toInstant(zone)
                    .plusSeconds((rng.nextInt(181) - 90) * 60L)
            val visit = if (rng.nextDouble() < listOf(0.95, 0.80, 0.22)[band]) candidate else null
            val changed = rng.nextDouble() < listOf(0.07, 0.51, 0.25)[band]
            val preChange = candidate.minusSeconds(600 + rng.nextInt(7200).toLong())
            val during = rng.nextInt(4) == 0
            val initial = start.plusSeconds(600)
            val token = "$round-$key"
            feedback.getValue(group).record(token, requests[key].decision, visit, end)
            logs.getValue(group)[token] =
                TimingSample(
                    timing[key].anchor,
                    start,
                    end,
                    visit,
                    push,
                    if (!push || visit == null) null else if (changed) preChange else initial,
                )
            if (round < 3) continue
            ticks.add(Tick(initial, key, change = true))
            if (changed) ticks.add(Tick(preChange, key, change = true))
            if (visit != null) {
                ticks.add(Tick(visit, key, opening = true))
                ticks.add(Tick(visit.plusSeconds(300), key))
                if (during) ticks.add(Tick(visit.plusSeconds(900), key, change = true))
                ticks.add(Tick(visit.plusSeconds(7200), key))
                ticks.add(Tick(visit.plusSeconds(90000), key))
            }
        }
    }
    return Trial(ticks, old, new, coverage)
}

private suspend fun runTrial(trial: Trial, arm: Arm, push: Boolean): String {
    val jobs =
        when (arm) {
            Arm.DEMAND -> emptyList()
            Arm.V08 -> trial.baseline
            Arm.ECONOMY -> trial.optimized
            Arm.COVERAGE -> trial.coverage
        }
    val clock = TrialClock()
    val versions = IntArray(336)
    val registry = SimpleMeterRegistry()
    val metrics = CacheTelemetry("trial", registry)
    val cache =
        metrics.cache(
            CacheOnCue.create<Int, Int> {
                this.clock = clock
                dispatcher = Dispatchers.Unconfined
                storage = MemoryStorage(512, 128)
                maxAge = Duration.ofHours(96)
                refreshAfter = Duration.ofHours(24)
                source(metrics.source(CacheDataSource { versions[it] }))
            }
        )
    val hit = registry.get("cacheoncue.lookups").tag("outcome", "hit").counter()
    var reads = 0
    var visits = 0
    var fresh = 0
    var stale = 0
    var hitAtOpen = 0
    var misses = 0
    cache.use {
        for (tick in (trial.ticks + jobs).sortedBy { it.time }) {
            clock.at = tick.time
            when {
                tick.change -> {
                    versions[tick.key]++
                    if (push) it.invalidate(tick.key)
                }
                tick.job != null -> check(it.prepare(tick.job))
                else -> {
                    val before = hit.count()
                    val current = it.get(tick.key) == versions[tick.key]
                    val cached = hit.count() > before
                    reads++
                    if (!cached) misses++
                    if (!current) stale++
                    if (tick.opening) {
                        visits++
                        if (cached) hitAtOpen++
                        if (cached && current) fresh++
                    }
                }
            }
        }
    }
    val calls =
        registry.get("cacheoncue.calls").tag("operation", "source").counter().count().toInt()
    registry.close()
    val background = calls - misses - jobs.size
    check(background >= 0 && (!push || stale == 0))
    return listOf(arm, reads, visits, hitAtOpen, fresh, stale, misses, jobs.size, background, calls)
        .joinToString(",")
}

fun main(args: Array<String>): Unit = runBlocking {
    val file = File(args[0])
    file.parentFile.mkdirs()
    val seed = args[1].toLong()
    file.bufferedWriter().use { output ->
        output.appendLine(
            "seed,pattern,push,arm,reads,visits,opening_hits,fresh_openings,stale_reads,foreground,preloads,background,calls"
        )
        for (pattern in Pattern.entries) for (push in listOf(false, true)) {
            val trial = generateTrial(seed, pattern, push)
            for (arm in Arm.entries) output.appendLine(
                "$seed,$pattern,$push,${runTrial(trial,arm,push)}"
            )
        }
    }
    println("PASS independent prefetch replay, seed=$seed, 32 policy runs")
}
