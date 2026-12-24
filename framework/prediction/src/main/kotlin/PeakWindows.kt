package io.github.balus13.cacheoncue.prediction

import java.time.YearMonth

/** Limits overlapping inclusive windows per day, not request rate or storage bytes. */
object PeakWindows {
    class Plan internal constructor(
        val windows: List<PairedWindows.Window>,
        val baselinePeak: Int,
        val proposedPeak: Int,
        val fallback: Boolean,
    )

    @JvmSynthetic
    internal fun peak(windows: List<PairedWindows.Window>): Int {
        val changes = IntArray(33)
        for (window in windows) {
            changes[window.start.dayOfMonth]++
            changes[window.endInclusive.dayOfMonth + 1]--
        }
        var active = 0
        var maximum = 0
        for (change in changes) {
            active += change
            maximum = maxOf(maximum, active)
        }
        return maximum
    }

    /** Reject an infeasible baseline. Never drop a key to fit a limit. */
    @JvmStatic
    fun plan(month: YearMonth, inputs: List<PairedWindows.Input>, maxActive: Int): Plan {
        val baseline = original(month, inputs)
        return limit(baseline, PairedWindows.plan(month, inputs), maxActive)
    }

    internal fun original(month: YearMonth, inputs: List<PairedWindows.Input>): List<PairedWindows.Window> =
        java.util.List.copyOf(inputs.map {
            val day = it.center.dayOfMonth
            PairedWindows.Window(month.atDay(maxOf(1, day - 3)), month.atDay(minOf(month.lengthOfMonth(), day + 3)))
        })

    internal fun limit(baseline: List<PairedWindows.Window>, proposed: List<PairedWindows.Window>, maxActive: Int): Plan {
        val before = peak(baseline)
        require(before <= maxActive) { "Baseline exceeds daily key limit" }
        val after = peak(proposed)
        val fallback = after > maxActive
        return Plan(if (fallback) baseline else java.util.List.copyOf(proposed), before, after, fallback)
    }
}
