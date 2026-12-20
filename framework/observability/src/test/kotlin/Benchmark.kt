package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import io.github.balus13.cacheoncue.prediction.Estimate
import io.micrometer.prometheusmetrics.*
import java.io.File
import java.time.*
import java.util.Locale
import java.util.Random
import kotlin.math.ceil
import kotlinx.coroutines.*

internal enum class Strategy {
    CACHE_ASIDE,
    TTL,
    SWR,
    CACHEONCUE,
    CACHEONCUE_PUSH;

    val predictive
        get() = this == CACHEONCUE || this == CACHEONCUE_PUSH
}

private class ReplayClock : Clock() {
    var now = Instant.EPOCH

    override fun instant() = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
}

private data class Event(
    val at: Instant,
    val key: Int,
    val job: Preparation<Int>? = null,
    val update: Boolean = false,
    val first: Boolean = false,
)

private data class Workload(
    val events: List<Event>,
    val predictions: List<Pair<LocalDate, LocalDate?>>,
)

private fun generate(seed: Long, drift: Boolean): Workload {
    val random = Random(seed)
    val events = mutableListOf<Event>()
    val predictions = mutableListOf<Pair<LocalDate, LocalDate?>>()
    val optimizer = AdaptiveOptimizer()
    val groups = List(7) { Segment(it, ZoneOffset.UTC, "monthly") }
    val feedback = groups.map { Feedback(it) }
    val planner = BudgetPlanner<Int, Int, Int>({ it % 7 }, { it })
    val history =
        List(420) { key -> List(12) { 9 + key % 11 + random.nextInt(3) - 1 }.toMutableList() }
    repeat(6) { round ->
        val month = YearMonth.of(2027, 1).plusMonths(round.toLong())
        val cutoff = month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        val end = month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        val requests =
            history.mapIndexed { key, days ->
                val dates =
                    Estimate.entries.associateWith { month.atDay(it.estimate(days.takeLast(3))) }
                val candidates = Candidates(groups[key % 7], cutoff, dates)
                Request(key, optimizer.decide(candidates, feedback[key % 7]))
            }
        val plans = planner.allocate(requests, (0..6).associateWith { 60 }, cutoff)
        for (plan in plans) {
            val key = plan.request.key
            val decision = plan.request.decision
            for (job in plan.jobs) events.add(Event(job.due, key, job))
            val day = 9 + key % 11 + random.nextInt(3) - 1
            history[key].add(day)
            val shift = if (drift && round >= 3) 3 else 0
            val date = month.atDay(day + shift)
            val visit =
                if (random.nextInt(10) == 0) null else date.atTime(12, 0).toInstant(ZoneOffset.UTC)
            predictions.add(decision.date to visit?.atZone(ZoneOffset.UTC)?.toLocalDate())
            feedback[key % 7].record("$round-$key", decision, visit, end)
            events.add(Event(cutoff.plusSeconds(3600), key, update = true))
            if (visit != null) {
                if (key % 4 == 0) events.add(Event(visit.minusSeconds(1800), key, update = true))
                events.add(Event(visit, key, first = true))
                events.add(Event(visit.plusSeconds(300), key))
                if (key % 5 == 0) events.add(Event(visit.plusSeconds(900), key, update = true))
                events.add(Event(visit.plusSeconds(7200), key))
                events.add(Event(visit.plusSeconds(90000), key))
            }
        }
    }
    return Workload(events.sortedBy { it.at }, predictions)
}

private fun ratio(n: Int, d: Int) =
    if (d == 0) "" else String.format(Locale.ROOT, "%.6f", n.toDouble() / d)

private suspend fun compare(
    work: Workload,
    strategy: Strategy,
    scenario: String,
    output: File,
): String {
    val clock = ReplayClock()
    val versions = IntArray(420)
    val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
    val signals = CacheTelemetry(strategy.name.lowercase(), registry)
    var reads = 0
    var stale = 0
    var calls = 0
    var foreground = 0
    var preloads = 0
    var firstHits = 0
    var freshFirst = 0
    var visits = 0
    val cache =
        signals.cache(
            CacheOnCue.create<Int, Int> {
                this.clock = clock
                dispatcher = Dispatchers.Unconfined
                storage = MemoryStorage(512, 128)
                maxAge =
                    when (strategy) {
                        Strategy.CACHE_ASIDE -> Duration.ofDays(365)
                        Strategy.TTL -> Duration.ofDays(1)
                        else -> Duration.ofDays(4)
                    }
                refreshAfter =
                    if (strategy == Strategy.SWR || strategy.predictive) Duration.ofDays(1)
                    else null
                source(
                    signals.source(
                        CacheDataSource { key ->
                            calls++
                            versions[key]
                        }
                    )
                )
            }
        )
    val hits = registry.get("cacheoncue.lookups").tag("outcome", "hit").counter()
    cache.use {
        for (e in work.events) {
            clock.now = e.at
            when {
                e.update -> {
                    versions[e.key]++
                    if (strategy == Strategy.CACHE_ASIDE || strategy == Strategy.CACHEONCUE_PUSH)
                        cache.invalidate(e.key)
                }
                e.job != null ->
                    if (strategy.predictive) {
                        check(cache.prepare(e.job))
                        preloads++
                    }
                else -> {
                    val before = hits.count()
                    val value = cache.get(e.key)
                    val hit = hits.count() > before
                    if (!hit) foreground++
                    if (value != versions[e.key]) stale++
                    if (e.first) {
                        visits++
                        if (hit) firstHits++
                        if (hit && value == versions[e.key]) freshFirst++
                    }
                    reads++
                }
            }
        }
    }
    check(reads == hits.count().toInt() + foreground)
    check(
        calls ==
            registry.get("cacheoncue.calls").tag("operation", "source").counter().count().toInt()
    )
    val background = calls - foreground - preloads
    check(background >= 0)
    val accuracy =
        if (strategy.predictive) {
            work.predictions.forEach { (expected, actual) -> signals.prediction(expected, actual) }
            val observed = work.predictions.filter { it.second != null }
            check(observed.size == visits)
            ratio(
                observed.count { (a, b) ->
                    kotlin.math.abs(a.toEpochDay() - b!!.toEpochDay()) <= 1
                },
                visits,
            )
        } else ""
    File(output, "$scenario-${strategy.name}.prom").writeText(registry.scrape())
    registry.close()
    return listOf(
            scenario,
            strategy,
            reads,
            visits,
            firstHits,
            freshFirst,
            hits.count().toInt(),
            stale,
            foreground,
            preloads,
            background,
            calls,
            ratio(hits.count().toInt(), reads),
            ratio(firstHits, visits),
            ratio(freshFirst, visits),
            ratio(stale, reads),
            ratio(reads - calls, reads),
            accuracy,
        )
        .joinToString(",")
}

/** Nearest rank, accepting samples sorted in ascending order. */
internal fun quantile(sorted: LongArray, q: Double): Long {
    require(sorted.isNotEmpty() && q > 0 && q <= 1)
    return sorted[ceil(q * sorted.size).toInt() - 1]
}

private suspend fun load(seed: Long, workers: Int): String = coroutineScope {
    val rng = Random(seed)
    val keys = IntArray(12000) { rng.nextInt(2048) }
    val samples = LongArray(keys.size)
    val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
    val signals = CacheTelemetry("load", registry)
    signals
        .cache(
            CacheOnCue.create<Int, Int> {
                storage = MemoryStorage(2048, 256)
                refreshAfter = null
                source(
                    signals.source(
                        CacheDataSource { key ->
                            delay(3)
                            key
                        }
                    )
                )
            }
        )
        .use { cache ->
            repeat(1024) { cache.get(it) }
            val backend = registry.get("cacheoncue.calls").tag("operation", "source").counter()
            val initial = backend.count().toInt()
            val start = System.nanoTime()
            List(workers) { worker ->
                    async(Dispatchers.Default) {
                        for (i in worker until keys.size step workers) {
                            val before = System.nanoTime()
                            check(cache.get(keys[i]) == keys[i])
                            samples[i] = System.nanoTime() - before
                        }
                    }
                }
                .awaitAll()
            val elapsed = System.nanoTime() - start
            val calls = backend.count().toInt() - initial
            registry.close()
            samples.sort()
            (listOf(workers, keys.size, calls, elapsed) +
                    listOf(0.50, 0.95, 0.99, 0.999).map { quantile(samples, it) })
                .joinToString(",")
        }
}

fun main(args: Array<String>): Unit = runBlocking {
    val output = File(args[0]).apply { mkdirs() }
    val seed = args[1].toLong()
    val comparison =
        mutableListOf(
            "scenario,strategy,reads,visits,first_hits,fresh_first,hits,stale,foreground,preloads,background,source_calls,hit_ratio,first_hit_ratio,fresh_first_ratio,stale_ratio,reduction_vs_uncached,within_one_day"
        )
    for (scenario in listOf("stable", "drift")) {
        val work = generate(seed, scenario == "drift")
        for (strategy in Strategy.entries) comparison.add(compare(work, strategy, scenario, output))
    }
    val latency =
        listOf(
            "workers,reads,source_calls,elapsed_ns,p50_ns,p95_ns,p99_ns,p999_ns",
            load(seed, 8),
            load(seed, 32),
        )
    File(output, "comparison.csv").writeText(comparison.joinToString("\n", postfix = "\n"))
    File(output, "latency.csv").writeText(latency.joinToString("\n", postfix = "\n"))
    File(output, "seed.txt").writeText("$seed\n")
    println("PASS seed=$seed, ten replays and 24,000 timed reads")
}
