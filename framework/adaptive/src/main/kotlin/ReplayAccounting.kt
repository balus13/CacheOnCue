package io.github.balus13.cacheoncue.adaptive

import java.time.Instant

/** Stable order of persisted counters in coc_work_v1. */
internal fun ReplayReport.toCounts(): IntArray {
    fun row(c: ReplayCounts) =
        intArrayOf(
            c.openings.fresh,
            c.openings.stale,
            c.openings.calls,
            c.reads,
            c.staleReads,
            c.foreground,
            c.preparations,
        )
    return intArrayOf(trial?.visits ?: 0) + row(economy) + row(coverage)
}

internal fun IntArray.report(source: String, end: Instant): ReplayReport {
    fun row(i: Int) =
        ReplayCounts(
            ProfileOutcome(this[i], this[i + 1], this[i + 2]),
            this[i + 3],
            this[i + 4],
            this[i + 5],
            this[i + 6],
            this[i + 2] - this[i + 5] - this[i + 6],
        )
    val a = row(1)
    val b = row(8)
    val trial = if (this[0] == 0) null else TrialPair(source, end, this[0], a.openings, b.openings)
    return ReplayReport(trial, a, b)
}
