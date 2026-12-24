package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Experimental margin comparison. Only the original dates are exposed for serving. */
class RiskShadow
@JvmOverloads
constructor(
    val group: String,
    val month: YearMonth,
    val zone: ZoneId,
    inputs: List<PairedWindows.Input>,
    val mode: Mode = Mode.GUARDED,
) {
    enum class Mode {
        GUARDED,
        ADAPTIVE,
    }

    val baseline: List<PairedWindows.Window> = PeakWindows.original(month, inputs)
    val width: Int
    val moved: Int
    private val selected: List<PairedWindows.Window>

    private class Row(
        val rank: Int,
        val recent: Int,
        val input: PairedWindows.Input,
        val index: Int,
    ) : Comparable<Row> {
        override fun compareTo(other: Row): Int {
            if (rank != other.rank) return rank.compareTo(other.rank)
            if (recent != other.recent) return recent.compareTo(other.recent)
            val date = input.center.compareTo(other.input.center)
            if (date != 0) return date
            val a = input.history
            val b = other.input.history
            for (i in 0 until minOf(a.size, b.size)) {
                if (a[i] != b[i]) return a[i].compareTo(b[i])
            }
            return a.size.compareTo(b.size)
        }
    }

    init {
        require(group.isNotBlank())
        val counts = IntArray(32)
        if (mode == Mode.GUARDED)
            for (row in inputs) {
                counts[row.center.dayOfMonth]++
            }
        val center = counts.indexOfFirst { it > inputs.size / 2 }
        val last = month.lengthOfMonth()
        var support = 0
        var singles = 0
        if (mode == Mode.GUARDED && center > 0 && center + 5 <= last) {
            for (row in inputs) {
                if (row.center.dayOfMonth != center) continue
                val days = row.history
                if (
                    days.size >= 6 &&
                        (days.size - 6 until days.size).all {
                            days[it] in maxOf(1, center - 3)..center
                        }
                )
                    continue
                val gain = days.count { it in center + 4..center + 5 }
                if (gain > 0) support++
                if (gain == 1) singles++
            }
        }
        var best = baseline
        var margin = 0L
        var chosen = 0
        if (mode == Mode.ADAPTIVE || center < 0 || (support > 0 && singles <= support / 2)) {
            for (w in 1..2) {
                val (candidate, score) = propose(inputs, w)
                if (score > margin) {
                    best = candidate
                    margin = score
                    chosen = w
                }
            }
        }
        selected = best
        width = chosen
        moved = baseline.indices.count { selected[it].endInclusive != baseline[it].endInclusive }
    }

    private fun propose(
        inputs: List<PairedWindows.Input>,
        w: Int,
    ): Pair<List<PairedWindows.Window>, Long> {
        val last = month.lengthOfMonth()
        val left = ArrayList<Row>()
        val right = ArrayList<Row>()
        for ((i, input) in inputs.withIndex()) {
            val days = input.history
            if (mode == Mode.GUARDED && days.size < 6) continue
            val start = baseline[i].start.dayOfMonth
            val end = baseline[i].endInclusive.dayOfMonth
            var highest = 0
            var donor = days.size >= 6
            var missing = false
            var gain = 0
            var losses = 0
            for (j in days.indices) {
                val d = days[j]
                if (j >= days.size - 6) {
                    if (d == 0) missing = true
                    if (d !in start..end - 3) donor = false
                    highest = maxOf(highest, d)
                }
                if (d in end - w + 1..end) losses++
                if (d in end + 1..end + w) gain++
            }
            if (mode == Mode.GUARDED && missing) continue
            val scale = 360360 / (days.size + 2)
            if (donor) {
                left.add(Row((w + losses) * scale, highest, input, i))
            } else if (end + w <= last) {
                if (gain >= 2 || (mode == Mode.ADAPTIVE && gain > 0))
                    right.add(Row(-gain * scale, 0, input, i))
            }
        }
        left.sort()
        right.sort()
        var n = 0
        while (n < minOf(left.size, right.size) && left[n].rank + right[n].rank < 0) n++
        fun List<Row>.splits(k: Int) = k < size && this[k - 1].compareTo(this[k]) == 0
        while (n > 0 && (left.splits(n) || right.splits(n))) n--
        if (n == 0) return baseline to 0L
        var score = 0L
        val dates = Array(last) { month.atDay(it + 1) }
        val result = baseline.toMutableList()
        fun shift(row: Row, delta: Int) {
            val original = baseline[row.index]
            result[row.index] =
                PairedWindows.Window(
                    original.start,
                    dates[original.endInclusive.dayOfMonth + delta - 1],
                )
            score -= row.rank
        }
        for (i in 0 until n) {
            shift(left[i], -w)
            shift(right[i], w)
        }
        return if (PeakWindows.peak(result) <= PeakWindows.peak(baseline)) result to score
        else baseline to 0L
    }

    fun score(actualDays: List<Int>, knownAt: Instant): WindowShadow.Result {
        require(knownAt >= month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
        require(actualDays.size == baseline.size)
        var hits = 0
        var wins = 0
        var losses = 0
        for ((i, day) in actualDays.withIndex()) {
            require(day in 0..month.lengthOfMonth())
            val start = baseline[i].start.dayOfMonth
            val before = day in start..baseline[i].endInclusive.dayOfMonth
            val after = day in start..selected[i].endInclusive.dayOfMonth
            if (before) hits++
            if (after && !before) wins++
            if (before && !after) losses++
        }
        return WindowShadow.Result(group, month, zone, knownAt, baseline.size, hits, wins, losses)
    }
}
