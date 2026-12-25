package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.CacheOnCue
import java.time.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import org.junit.Test

class OutageRecoveryTest {
    private val start = Instant.parse("2026-08-01T00:00:00Z")
    private val copies = ConcurrentHashMap<String, DisplayCopy<String>>()
    private val store =
        object : DisplayStore<String> {
            override suspend fun find(key: String) = copies[key]

            override suspend fun save(key: String, copy: DisplayCopy<String>) {
                copies[key] = copy
            }

            override suspend fun erase(key: String) {
                copies.remove(key)
            }
        }

    @Test
    fun simultaneousFailures() = runBlocking {
        val arrived = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val failed = setOf("1", "4", "7")
        val ui =
            DisplayReads(
                store,
                { key ->
                    if (arrived.incrementAndGet() == 7) gate.complete(Unit)
                    gate.await()
                    if (key in failed) throw RevisionUnavailable()
                    Revisioned("new-$key", 2)
                },
                { true },
                clock = Clock.fixed(start, ZoneOffset.UTC),
                ticks = { 0L },
            )
        withTimeout(10000) {
            (1..7)
                .map { id ->
                    async {
                        val key = id.toString()
                        copies[key] = DisplayCopy(Revisioned("old-$key", 1), start.minusSeconds(1))
                        val frames = ui.open(key, start).toList()
                        check(frames.size == 2 && frames.first().state == DisplayState.PRIOR_BILL)
                        check(frames.first().value == "old-$key")
                        if (key in failed) {
                            check(frames.last().state == DisplayState.UNAVAILABLE)
                            check(frames.last().value == null && copies[key]!!.item.revision == 1L)
                        } else {
                            check(frames.last().state == DisplayState.CONFIRMED)
                            check(
                                frames.last().value == "new-$key" &&
                                    copies[key]!!.item.revision == 2L
                            )
                        }
                    }
                }
                .awaitAll()
        }
        val rates = ui.meter.rates()
        check(rates.openings == 7L && rates.snapshots == 7L && rates.fresh == 4L)
    }

    @Test
    fun longOutage() = runBlocking {
        copies["a"] = DisplayCopy(Revisioned("old", 1), start)
        fun reader(day: Long, online: Boolean) =
            DisplayReads(
                store,
                {
                    if (!online) throw RevisionUnavailable()
                    Revisioned("recovered", 6)
                },
                { true },
                clock = Clock.fixed(start.plus(Duration.ofDays(day)), ZoneOffset.UTC),
            )
        val invoice = start.plus(Duration.ofDays(30))
        check(
            reader(89, false).open("a", invoice).toList().map { it.state } ==
                listOf(DisplayState.PRIOR_BILL, DisplayState.UNAVAILABLE)
        )
        for (day in listOf(90L, 120L)) {
            val frame = reader(day, false).open("a", invoice).toList().single()
            check(frame.state == DisplayState.UNAVAILABLE && frame.value == null)
            check(copies["a"]!!.verifiedAt == start)
        }
        val restored = reader(120, true).open("a", invoice).toList().single()
        check(restored.state == DisplayState.CONFIRMED && restored.value == "recovered")
        check(reader(121, false).open("a").toList().first().value == "recovered")
    }

    @Test
    fun strictReadsRequireRecovery() = runBlocking {
        var rev = 1L
        var online = true
        CacheOnCue.create<String, Revisioned<Long>> { source { Revisioned(rev, rev) } }
            .use { cache ->
                val reader =
                    ConfirmedReads(cache) { if (online) rev else throw RevisionUnavailable() }
                check(reader.get("a") == 1L)
                online = false
                rev = 6L
                check(runCatching { reader.get("a") }.exceptionOrNull() is RevisionUnavailable)
                online = true
                check(reader.get("a") == 6L)
            }
    }
}
