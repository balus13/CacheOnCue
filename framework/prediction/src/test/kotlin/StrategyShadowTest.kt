package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class StrategyShadowTest {
    private val target = YearMonth.of(2025, 1)
    private val zone = ZoneOffset.UTC
    private fun rows(m: YearMonth, d: Int = 10) = List(20) {
        PairedWindows.Input(m.atDay(d), List(6) { if (it == 0) d else d+4 })
    }
    private fun report(age: Long, p: Int, a: Int, delay: Long = 0): StrategyShadow.Report {
        val m = target.minusMonths(age)
        val time = m.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().plusSeconds(delay)
        fun result(n: Int) = WindowShadow.Result("g", m, zone, time, 20, 10, maxOf(0,n), maxOf(0,-n))
        return StrategyShadow.Report(CohortProfile(rows(m)), result(p), result(a), StrategyShadow.Strategy.BASELINE)
    }
    private fun pick(vararg reports: StrategyShadow.Report) =
        StrategyShadow("g", target, zone, rows(target), reports.toList()).strategy

    @Test fun requiresClosedConsecutiveEvidence() {
        val old = report(3, 2, 1)
        val mid = report(2, 2, 1)
        assertEquals(StrategyShadow.Strategy.BASELINE, pick(old, mid))
        assertEquals(StrategyShadow.Strategy.BASELINE, pick(old, mid, report(1, 1, 1, 1)))
        assertEquals(StrategyShadow.Strategy.PAIRED, pick(mid, old, report(1, 0, 0)))
        assertEquals(StrategyShadow.Strategy.ADAPTIVE, pick(old, mid, report(1, -1, 0)))
        assertEquals(StrategyShadow.Strategy.BASELINE, pick(old, mid, report(1, -1, -1)))
        assertThrows(IllegalArgumentException::class.java) { pick(old, old) }
    }

    @Test fun detectsDriftAtTheBoundary() {
        val history = (1L..3L).map { report(it, 2, 1) }
        fun trial(n: Int, row: PairedWindows.Input) = StrategyShadow(
            "g", target, zone, rows(target).drop(n) + List(n) { row }, history)
        for (changed in listOf(rows(target, 20).first(), PairedWindows.Input(target.atDay(10), listOf(0)))) {
            assertFalse(trial(4, changed).drift)
            val guarded = trial(5, changed)
            assertTrue(guarded.drift)
            assertEquals(StrategyShadow.Strategy.PAIRED, guarded.beforeDrift)
            assertEquals(StrategyShadow.Strategy.BASELINE, guarded.strategy)
        }
    }

    @Test fun breaksTiesAndKeepsBaseline() {
        val history = (1L..3L).map { report(it, 1, 1) }
        val trial = StrategyShadow("g", target, zone, rows(target), history)
        assertEquals(StrategyShadow.Strategy.ADAPTIVE, trial.strategy)
        assertEquals(StrategyShadow.Strategy.BASELINE, StrategyShadow("other", target, zone, rows(target), history).strategy)
        assertTrue(trial.baseline.all { it.endInclusive.dayOfMonth == 13 })
        assertThrows(IllegalArgumentException::class.java) { trial.score(List(20) { 1 }, Instant.EPOCH) }
    }
}
