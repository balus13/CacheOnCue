package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.adaptive.*
import java.io.File
import java.time.*
import java.util.BitSet
import java.util.Random
import kotlinx.coroutines.*

private enum class StudyStrategy {
    TTL,
    SWR,
    FIXED,
    ADAPTIVE,
    BOUNDED,
}

private class StudyClock(var value: Instant) : Clock() {
    override fun instant() = value

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = fixed(value, zone)
}

private enum class Step {
    CHANGE,
    PREPARE,
    OPEN,
    READ,
}

private class Action(
    val at: Instant,
    val key: Int,
    val step: Step,
    val job: Preparation<Int>? = null,
)

private class Summary {
    var reads = 0
    var visits = 0
    var fresh = 0
    var staleOpen = 0
    var stale = 0
    var foreground = 0
    var calls = 0
    var jobs = 0
    val hours = IntArray(31 * 24)

    fun row(): String {
        val background = calls - foreground - jobs
        check(background >= 0 && calls == hours.sum() && visits * 3 == reads)
        return listOf(
                visits,
                reads,
                fresh,
                staleOpen,
                stale,
                foreground,
                jobs,
                background,
                calls,
                hours.max(),
            )
            .joinToString(",")
    }
}

private val boundary = Instant.parse("2029-05-01T00:00:00Z")
private val refresh = Duration.ofMinutes(15)
private val expiry = Duration.ofHours(96)
private const val chunk = 1000

private class Region(val id: Int, seed: Long) {
    val budget =
        DispatchBudget<Int>(
            id.toString(),
            boundary,
            boundary.plusSeconds(31 * 86400L),
            120000,
            12000,
        ) {
            (it % 7).toString()
        }
    val push = id % 2 == 0
    private val rng = Random(seed + id * 100003L)
    private val planner = PrefetchPlanner<Int, Int, Int>({ it % 7 }, { it })
    private val history =
        List(2) { band ->
            val train = Random(39017L + id * 101 + band)
            val anchor = LocalDateTime.of(2029, 4, 15, 12, 0)
            val rows =
                List(128) { n ->
                    val visit = anchor.toInstant(ZoneOffset.UTC).plusSeconds(offset(train, band))
                    val change = if (changed(train)) visit.minusSeconds(3600) else null
                    n.toString() to
                        TimingSample(
                            anchor,
                            Instant.parse("2029-04-01T00:00:00Z"),
                            boundary,
                            visit,
                            push,
                            if (push) change else null,
                        )
                }
            TimingHistory(Segment(id, ZoneOffset.UTC, "band-$band"), rows.toMap())
        }

    private fun offset(random: Random, band: Int): Long {
        val spread = if (band == 0) 5 else 2160
        return (random.nextInt(spread * 2 + 1) - spread) * 60L
    }

    private fun changed(random: Random) = random.nextInt(100) < (10 + id * 5)

    suspend fun wave(keys: List<Int>, totals: Map<StudyStrategy, Summary>) {
        val batch =
            keys.map { k ->
                val index = k / 7
                val anchor = LocalDateTime.of(2029, 5, 10 + index % 10, 8 + id, 0)
                TimingRequest(k, anchor, history[(index / 10) % 2])
            }
        val fixed =
            batch.map { r ->
                val due = r.anchor.toInstant(ZoneOffset.UTC).minusSeconds(86400)
                Preparation(r.key, Tier.HOT, due, due.plusSeconds(300))
            }
        val policy = TimingPolicy.coverage(keys.size).copy(refreshAfter = refresh, maxAge = expiry)
        val plans = planner.plan(batch, mapOf(id to policy), boundary)
        // Freeze both schedules before drawing any May visits or version changes.
        val trace = ArrayList<Action>()
        for (r in batch) {
            val key = r.key
            val visit = r.anchor.toInstant(ZoneOffset.UTC).plusSeconds(offset(rng, (key / 70) % 2))
            if (changed(rng)) trace.add(Action(visit.minusSeconds(3600), key, Step.CHANGE))
            trace.add(Action(visit, key, Step.OPEN))
            trace.add(Action(visit.plusSeconds(300), key, Step.READ))
            if (rng.nextInt(5) == 0) trace.add(Action(visit.plusSeconds(720), key, Step.CHANGE))
            trace.add(Action(visit.plusSeconds(1500), key, Step.READ))
        }
        trace.sortWith(compareBy({ it.at }, { it.step.ordinal }, { it.key }))
        for (arm in totals.keys) {
            val jobs =
                when (arm) {
                    StudyStrategy.FIXED -> fixed
                    StudyStrategy.ADAPTIVE -> plans.mapNotNull { it.job }
                    StudyStrategy.BOUNDED ->
                        plans
                            .filter {
                                push && !it.drift && it.score?.lead == Duration.ofMinutes(10)
                            }
                            .mapNotNull { it.job }
                    else -> emptyList()
                }
            val ordered =
                if (jobs.isEmpty()) trace
                else
                    (trace + jobs.map { Action(it.due, it.key, Step.PREPARE, it) }).sortedWith(
                        compareBy({ it.at }, { it.step.ordinal }, { it.key })
                    )
            replay(arm, keys.first(), ordered, totals.getValue(arm))
        }
    }

    private suspend fun replay(
        arm: StudyStrategy,
        base: Int,
        actions: List<Action>,
        stats: Summary,
    ) {
        val time = StudyClock(boundary)
        val versions = IntArray(chunk)
        var hit: Boolean? = null
        val observation =
            CacheObservation(ThreadLocal<Boolean>().asContextElement(true)) { hit = it }
        val cache =
            CacheOnCue.create<Int, Int> {
                clock = time
                storage = MemoryStorage(chunk, 128)
                maxAge = if (arm == StudyStrategy.TTL) refresh else expiry
                refreshAfter = if (arm == StudyStrategy.TTL) null else refresh
                dispatcher = Dispatchers.Unconfined
                source(
                    CacheDataSource { key ->
                        stats.calls++
                        stats.hours[
                                ((time.value.epochSecond - boundary.epochSecond) / 3600).toInt()]++
                        versions[(key - base) / 7]
                    }
                )
            }
        cache.use {
            withContext(observation) {
                for (a in actions) {
                    time.value = a.at
                    val i = (a.key - base) / 7
                    when (a.step) {
                        Step.CHANGE -> {
                            versions[i]++
                            if (push) cache.invalidate(a.key)
                        }
                        Step.PREPARE -> {
                            val job = checkNotNull(a.job)
                            if (
                                arm == StudyStrategy.BOUNDED &&
                                    budget.claim(job, a.at, PrefetchProfile.COVERAGE) !=
                                        Admission.ACCEPTED
                            )
                                continue
                            check(cache.prepare(job))
                            stats.jobs++
                        }
                        else -> {
                            hit = null
                            val current = cache.get(a.key) == versions[i]
                            val cached = checkNotNull(hit)
                            stats.reads++
                            if (!cached) stats.foreground++
                            if (!current) stats.stale++
                            if (a.step == Step.OPEN) {
                                stats.visits++
                                if (cached && current) stats.fresh++
                                if (!current) stats.staleOpen++
                            }
                        }
                    }
                }
            }
        }
    }
}

fun main(args: Array<String>): Unit = runBlocking {
    val file = File(args[0])
    val users = args[1].toInt()
    val seed = args[2].toLong()
    require(users in 7..4000000)
    file.parentFile.mkdirs()
    val bounded = args.getOrNull(3) == "bounded"
    val arms =
        if (bounded) listOf(StudyStrategy.SWR, StudyStrategy.ADAPTIVE, StudyStrategy.BOUNDED)
        else StudyStrategy.entries.filterNot { it == StudyStrategy.BOUNDED }
    val seen = BitSet(users)
    file.bufferedWriter().use { out ->
        out.appendLine(
            "seed,source,push,arm,visits,reads,fresh,stale_open,stale_reads,foreground,preloads,background,calls,peak_hour"
        )
        for (id in 0..6) {
            val region = Region(id, seed)
            val totals = arms.associateWith { Summary() }
            var key = id
            while (key < users) {
                val keys = ArrayList<Int>(chunk)
                while (keys.size < chunk && key < users) {
                    check(!seen[key])
                    seen.set(key)
                    keys.add(key)
                    key += 7
                }
                region.wave(keys, totals)
            }
            for ((arm, stats) in totals) {
                check(stats.visits == (users - 1 - id) / 7 + 1)
                if (region.push) check(stats.stale == 0)
                out.appendLine("$seed,${id+1},${region.push},$arm,${stats.row()}")
            }
            if (bounded) {
                val actual = totals.getValue(StudyStrategy.BOUNDED)
                check(actual.jobs == region.budget.used() && actual.jobs <= 120000)
                check(region.budget.peakHour() <= 12000 && actual.staleOpen == 0)
                println("Source ${id+1} peak hourly preparations ${region.budget.peakHour()}")
            }
            out.flush()
            println("PASS source ${id+1}, ${seen.cardinality()} unique keys so far")
        }
    }
    check(seen.cardinality() == users)
}
