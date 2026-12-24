package io.github.balus13.cacheoncue.prediction

import java.time.LocalDate
import java.time.YearMonth

/** Opt-in redistribution of a three-day radius within a single monthly budget. */
object PairedWindows {
    /** Oldest first, one day per closed month. Zero means no observed event. */
    class Input(val center: LocalDate, history: List<Int>) {
        val history: List<Int> = java.util.List.copyOf(history)

        init {
            require(this.history.size in 1..12 && this.history.all { it in 0..31 })
        }
    }

    class Window(val start: LocalDate, val endInclusive: LocalDate)

    private class Rank(val index: Int, val rate: Int, val recent: Int, val input: Input) :
        Comparable<Rank> {
        override fun compareTo(other: Rank): Int {
            if (rate != other.rate) return rate.compareTo(other.rate)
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

    /**
     * Provide one entry per selected key in the same source, zone and month. Output follows input
     * order. Only end dates move, by two days in matched pairs.
     */
    @JvmStatic
    fun plan(month: YearMonth, inputs: List<Input>): List<Window> {
        val donors = ArrayList<Rank>()
        val recipients = ArrayList<Rank>()
        val last = month.lengthOfMonth()
        val dates = Array(last) { month.atDay(it + 1) }
        val result = ArrayList<Window>(inputs.size)
        for ((i, row) in inputs.withIndex()) {
            require(row.center.year == month.year && row.center.monthValue == month.monthValue)
            val center = row.center.dayOfMonth
            val start = maxOf(1, center - 3)
            val end = minOf(last, center + 3)
            result.add(Window(dates[start - 1], dates[end - 1]))
            val days = row.history
            // Exact rates for every supported length. Do not split identical histories.
            val scale = 27720 / days.size
            var recent = 0
            var donor = days.size >= 6
            if (donor)
                for (j in days.size - 6 until days.size) {
                    val day = days[j]
                    if (day !in start..end - 3) {
                        donor = false
                        break
                    }
                    recent = maxOf(recent, day)
                }
            if (donor) {
                val risk = days.count { it in end - 1..end }
                donors.add(Rank(i, risk * scale, recent, row))
            } else if (end + 2 <= last) {
                val gain = days.count { it in end + 1..end + 2 }
                if (gain > 0) recipients.add(Rank(i, -gain * scale, 0, row))
            }
        }
        donors.sort()
        recipients.sort()
        fun List<Rank>.splits(n: Int) = n < size && this[n - 1].compareTo(this[n]) == 0
        var count = minOf(donors.size, recipients.size)
        while (count > 0 && (donors.splits(count) || recipients.splits(count))) count--
        fun shift(index: Int, days: Int) {
            val before = result[index]
            result[index] = Window(before.start, dates[before.endInclusive.dayOfMonth + days - 1])
        }
        for (i in 0 until count) {
            shift(donors[i].index, -2)
            shift(recipients[i].index, 2)
        }
        return result
    }
}
