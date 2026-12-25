package io.github.balus13.cacheoncue.adaptive

import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Test

class InvoiceTest {
    private val now = Instant.parse("2026-08-01T00:00:00Z")

    private class Memory : DisplayStore<String> {
        var entry: DisplayCopy<String>? = null

        override suspend fun save(key: String, copy: DisplayCopy<String>) {
            entry = copy
        }

        override suspend fun find(key: String) = entry

        override suspend fun erase(key: String) {
            entry = null
        }
    }

    @Test
    fun split() = runBlocking {
        val store = Memory()
        var tick = 0L
        val ui =
            DisplayReads(
                store,
                {
                    tick += 1_000_000_000
                    Revisioned("new", 2)
                },
                { true },
                clock = Clock.fixed(now, ZoneOffset.UTC),
                ticks = { tick },
            )
        check(ui.meter.rates().instantDisplayRate == null)
        store.entry = DisplayCopy(Revisioned("old", 1), now.minusSeconds(1))
        val frames = ui.open("a", now).toList()
        check(frames.map { it.state } == listOf(DisplayState.PRIOR_BILL, DisplayState.CONFIRMED))
        check(frames.map { it.value } == listOf("old", "new"))
        check(ui.open("a", now).first().state == DisplayState.CHECKING)
        val r = ui.meter.rates()
        check(r.snapshots == 2L && r.displays == 2L && r.fresh == 0L)
    }

    @Test
    fun limits() = runBlocking {
        val store = Memory()
        val ui =
            DisplayReads(
                store,
                { Revisioned("new", 2) },
                { true },
                clock = Clock.fixed(now, ZoneOffset.UTC),
                ticks = { 0L },
            )
        for (age in listOf(-1L, 90L, 91L)) {
            store.entry = DisplayCopy(Revisioned("old", 1), now.minus(Duration.ofDays(age)))
            check(ui.open("a").single().state == DisplayState.CONFIRMED)
        }
        store.erase("a")
        check(ui.open("a").single().state == DisplayState.CONFIRMED)
        val r = ui.meter.rates()
        check(r.snapshots == 0L && r.fresh == 4L && r.displays == 4L)
    }

    @Test
    fun unavailable() = runBlocking {
        val store = Memory()
        val ui =
            DisplayReads(
                store,
                { throw RevisionUnavailable() },
                { it == "ok" },
                clock = Clock.fixed(now, ZoneOffset.UTC),
            )
        check(runCatching { ui.open("denied").toList() }.exceptionOrNull() is SecurityException)
        check(ui.open("ok").single().state == DisplayState.UNAVAILABLE)
        store.entry = DisplayCopy(Revisioned("old", 1), now)
        check(
            ui.open("ok").toList().map { it.state } ==
                listOf(DisplayState.CHECKING, DisplayState.UNAVAILABLE)
        )
    }

    @Test
    fun calendar() {
        val c = BillingCalendar("B1", 31, ZoneId.of("America/New_York"))
        check(c.expected(YearMonth.of(2024, 2)) == Instant.parse("2024-02-29T05:00:00Z"))
        check(c.expected(YearMonth.of(2026, 2)) == Instant.parse("2026-02-28T05:00:00Z"))
        val m = YearMonth.of(2026, 7)
        val at = c.expected(m)
        check(c.cycle(at.minusSeconds(1)) == m.minusMonths(1))
        check(runCatching { c.completed(m, at, at.minusSeconds(1)) }.isFailure)
        check(runCatching { c.completed(m, at, c.expected(m.plusMonths(1))) }.isFailure)
        val e = c.completed(m, now, now)
        check(e.window(LocalDate.of(2026, 8, 2), 3) == now)
        check(runCatching { e.window(LocalDate.of(2026, 9, 5), 1) }.isFailure)
    }
}
