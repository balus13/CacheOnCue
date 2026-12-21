package io.github.balus13.cacheoncue.storage

import io.github.balus13.cacheoncue.adaptive.*
import java.time.*
import java.util.UUID
import javax.sql.DataSource
import kotlinx.coroutines.*

internal suspend fun distributedProbe(pool: DataSource, stage: String) {
    val scale = stage == "distributed"
    val layout =
        CycleLayout(
            if (scale) "scale" else "test",
            "catalog",
            ZoneOffset.UTC,
            YearMonth.of(2028, 4),
            setOf("east", "west"),
            4,
            "frozen-v1",
        )
    val policy = TimingPolicy(2000, refreshAfter = null)
    val guard = SourceGuard(policy, minVisits = 1)
    val cycle = DistributedCycle(pool, layout, guard, false, pageSize = if (scale) 2048 else 1)
    val at = layout.month.atDay(15).atTime(9, 0)
    val open = at.toInstant(ZoneOffset.UTC)
    val previous = at.minusMonths(1)
    val sample =
        TimingSample(
            previous,
            previous.minusDays(2).toInstant(ZoneOffset.UTC),
            layout.start,
            previous.toInstant(ZoneOffset.UTC),
            true,
        )
    val history =
        TimingHistory(
            Segment("catalog", ZoneOffset.UTC, "a"),
            List(10) { it.toString() to sample }.toMap(),
        )
    fun requests(index: Int) =
        List(if (scale) 1000 else 4) { "k$it" }
            .filter { layout.shard(it) == index }
            .map { TimingRequest(it, at, history) }
    fun event(id: Int, key: Int, offset: Long = 0, change: Boolean = false) =
        JournalEvent(UUID(0, id.toLong()), "k$key", open.plusNanos(offset), change)
    when (stage) {
        "distributed" -> {
            cycle.initialize()
            val started = System.nanoTime()
            repeat(400) { batch ->
                val writer = if (batch % 2 == 0) "east" else "west"
                cycle.append(
                    writer,
                    List(5000) { i ->
                        val id = batch * 5000 + i
                        event(id, id % 1000, (id / 1000).toLong())
                    },
                )
            }
            layout.writers.forEach { cycle.closeWriter(it, layout.end) }
            val runs = coroutineScope {
                List(2) {
                        async {
                            cycle.runWorker(
                                Clock.fixed(layout.end, layout.zone),
                                ::requests,
                                Duration.ofMillis(50),
                            )
                        }
                    }
                    .awaitAll()
            }
            val result = runs.single { it.committed }
            check(runs.all { it.state == result.state && it.report.trial == result.report.trial })
            val report = result.report
            check(result.committed && report.trial?.visits == 1000)
            for (c in listOf(report.economy, report.coverage)) {
                check(
                    c.reads == 2000000 &&
                        c.openings.fresh == 1000 &&
                        c.openings.calls == 1000 &&
                        c.staleReads == 0
                )
            }
            println(
                "PASS durable replay, 2000000 events, 1000 keys, two workers, elapsedMs=" +
                    (System.nanoTime() - started) / 1000000
            )
        }
        "plan" -> {
            cycle.initialize()
            cycle.append("east", listOf(event(1, 0), event(1, 0), event(2, 1)))
            check(
                runCatching { cycle.append("west", listOf(event(0, 0, 4), event(1, 2))) }.isFailure
            )
            check(runCatching { cycle.closeWriter("east", layout.end.minusNanos(1)) }.isFailure)
            // The west process exits after persisting an event but before sealing its feed.
            cycle.append("west", listOf(event(3, 2)))
            cycle.closeWriter("east", layout.end)
            check(cycle.work(layout.end, ::requests) == null)
            check(cycle.finish(layout.end) == null)
            println("PASS writer barrier, duplicate and conflicting batches")
        }
        "repair" -> {
            cycle.initialize()
            check(runCatching { cycle.append("east", listOf(event(9, 0))) }.isFailure)
            check(
                runCatching { DistributedCycle(pool, layout, guard, true).initialize() }.isFailure
            )
            // The replacement retries after the last available connection has been returned.
            val limited =
                object : DataSource by pool {
                    var held: java.sql.Connection? = null

                    override fun getConnection(): java.sql.Connection {
                        if (held?.isClosed == false)
                            throw java.sql.SQLTransientConnectionException("pool full")
                        return pool.connection.also { held = it }
                    }
                }
            val replacement = DistributedCycle(limited, layout, guard, false, pageSize = 1)
            limited.connection.use {
                check(
                    runCatching { replacement.closeWriter("west", layout.end) }.exceptionOrNull()
                        is java.sql.SQLTransientConnectionException
                )
            }
            check(replacement.finish(layout.end) == null)
            check(replacement.work(layout.end, ::requests) == null)
            replacement.append(
                "west",
                listOf(event(1, 0), event(3, 2), event(4, 3), event(6, 0, 2), event(5, 0, 1, true)),
            )
            replacement.closeWriter("west", layout.end)
            check(runCatching { cycle.work(layout.end) { error("lost worker") } }.isFailure)
            check(cycle.work(layout.end, ::requests) == 0)
            check(cycle.finish(layout.end) == null)
            println("PASS interrupted worker and first durable shard")
        }
        "race" -> {
            val completed = coroutineScope {
                List(6) { async { cycle.work(layout.end, ::requests) } }
                    .awaitAll()
                    .filterNotNull()
                    .sorted()
            }
            check(completed == listOf(1, 2, 3))
            val results = coroutineScope {
                List(3) { async { checkNotNull(cycle.finish(layout.end)) } }.awaitAll()
            }
            check(results.count { it.committed } == 1)
            check(!cycle.runWorker(Clock.fixed(layout.end, layout.zone), ::requests).committed)
            for (result in results) {
                check(
                    result.state.profile == PrefetchProfile.DEMAND &&
                        result.state.cause == DecisionCause.REPEAT_STALE
                )
                check(result.report.trial?.visits == 4)
                for (c in listOf(result.report.economy, result.report.coverage)) {
                    check(
                        c.reads == 5 &&
                            c.staleReads == 1 &&
                            c.openings.fresh == 4 &&
                            c.openings.calls == 4
                    )
                }
            }
            println(
                "PASS durable recovery, distributed replay, deduplication and single profile commit"
            )
        }
    }
}
