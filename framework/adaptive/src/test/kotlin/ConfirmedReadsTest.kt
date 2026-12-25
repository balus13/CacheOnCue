package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.*
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ConfirmedReadsTest {
    private var rev = 1L
    private var loads = 0

    private fun cache() =
        CacheOnCue.create<String, Revisioned<String>> {
            source {
                loads++
                Revisioned("v$rev", rev)
            }
        }

    @Test
    fun lostLastEventAndDuplicates() = runBlocking {
        cache().use { cache ->
            val c = ConfirmedReads(cache) { rev }
            check(c.get("x") == "v1")
            check(c.get("x") == "v1" && loads == 1)
            rev = 4
            check(c.read("x").value == "v4" && loads == 2)
            c.onPush("x")
            c.onPush("x")
            check(c.get("x") == "v4" && loads == 3)
        }
    }

    @Test
    fun failClosed() = runBlocking {
        cache().use { cache ->
            val c = ConfirmedReads(cache) { rev }
            check(c.get("x") == "v1")
            for (head in listOf<Long?>(null, -1, 99)) {
                check(
                    runCatching { ConfirmedReads(cache) { head }.get("x") }.exceptionOrNull()
                        is IllegalStateException
                )
            }
            check(
                runCatching { ConfirmedReads(cache) { error("offline") }.get("x") }
                    .exceptionOrNull()
                    ?.message == "offline"
            )
            rev = 5
            check(c.get("x") == "v5")
        }
    }

    @Test
    fun changesDuringRepair() = runBlocking {
        cache().use { cache ->
            var probes = 0
            val c =
                ConfirmedReads(cache) {
                    probes++
                    ++rev
                }
            check(runCatching { c.refresh("x") }.isFailure)
            check(loads == 2 && probes == 2)
        }
    }

    @Test
    fun perSourceWindow() {
        val start = Instant.parse("2026-05-01T00:00:00Z")
        val end = start.plusSeconds(31 * 86400)
        fun row(n: Int) = SignalEvidence("b", start, 100, n)
        val rows = listOf(30, 75, 61, 10, 1).map(::row)
        check(WindowChoice.select(rows, 1, 4) == null)
        val choice = WindowChoice.select(rows, 1, 1)!!
        check(choice.shift == -2)
        check(WindowChoice.select(rows, 1, 1, listOf(0, 0, 32, 0, 0))!!.shift == -1)
        check(runCatching { WindowChoice.select(rows, 1, 1, listOf(0, 0, 40, 0, 0)) }.isFailure)
        val base = SignalBaseline("b", start, 100, 20, 90, 19, 0, 1500)
        val gate = SourceWindows<String>(base, start, end, 2, 1) { "b" }
        val date = LocalDate.of(2026, 5, 2)
        val now = start.plusSeconds(3600)
        fun claim(k: String, up: Boolean) = gate.claim(k, date, ZoneOffset.UTC, choice, now, up)
        check(claim("x", false) == Admission.DISABLED)
        check(claim("x", true) == Admission.ACCEPTED)
        check(claim("x", true) == Admission.DUPLICATE)
        check(claim("y", true) == Admission.HOUR_LIMIT)
        check(
            choice.job(
                "x",
                date,
                ZoneOffset.UTC,
                start.plusSeconds(65 * 86400),
                end.plusSeconds(65 * 86400),
            ) == null
        )
    }

    @Test
    fun policyOnlyOnOutage() = runBlocking {
        cache().use { cache ->
            val at = cache.read("display").verifiedAt
            val policy = { k: String ->
                if (k == "display") ReadPolicy(Duration.ofSeconds(30)) else ReadPolicy()
            }
            fun time(offset: Long) = Clock.fixed(at.plusSeconds(offset), ZoneOffset.UTC)
            val c = ConfirmedReads(cache) { throw RevisionUnavailable() }
            check(!c.inspect("display", time(30), policy).confirmed)
            check(runCatching { c.get("display") }.isFailure)
            check(runCatching { c.inspect("payment", time(0), policy) }.isFailure)
            for (t in listOf(-1L, 31L)) check(
                runCatching { c.inspect("display", time(t), policy) }.isFailure
            )
            var probes = 0
            val race =
                ConfirmedReads(cache) { if (++probes == 1) 99L else throw RevisionUnavailable() }
            check(runCatching { race.inspect("display", time(5), policy) }.isFailure)
            check(probes == 2)
            check(
                runCatching { ConfirmedReads(cache) { null }.inspect("display", time(0), policy) }
                    .isFailure
            )
        }
    }
}
