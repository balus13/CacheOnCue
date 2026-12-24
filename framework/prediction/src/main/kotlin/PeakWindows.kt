package io.github.balus13.cacheoncue.prediction

import java.time.YearMonth

/** Limits overlapping inclusive windows per day, not request rate or storage bytes. */
object PeakWindows {
    class Plan
    internal constructor(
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

    internal fun original(
        month: YearMonth,
        inputs: List<PairedWindows.Input>,
    ): List<PairedWindows.Window> {
        val last = month.lengthOfMonth()
        val dates = Array(last) { month.atDay(it + 1) }
        val windows = ArrayList<PairedWindows.Window>(inputs.size)
        for (input in inputs) {
            val center = input.center
            require(center.year == month.year && center.monthValue == month.monthValue)
            val day = center.dayOfMonth
            windows.add(
                PairedWindows.Window(dates[maxOf(0, day - 4)], dates[minOf(last, day + 3) - 1])
            )
        }
        return java.util.Collections.unmodifiableList(windows)
    }

    internal fun limit(
        baseline: List<PairedWindows.Window>,
        proposed: List<PairedWindows.Window>,
        maxActive: Int,
    ): Plan {
        val before = peak(baseline)
        require(before <= maxActive) { "Baseline exceeds daily key limit" }
        val after = peak(proposed)
        val fallback = after > maxActive
        return Plan(
            if (fallback) baseline else java.util.List.copyOf(proposed),
            before,
            after,
            fallback,
        )
    }
}
