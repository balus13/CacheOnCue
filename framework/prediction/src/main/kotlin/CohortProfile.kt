package io.github.balus13.cacheoncue.prediction

/** Aggregate evidence from the shortlist before any outcomes are observed. */
class CohortProfile(inputs: List<PairedWindows.Input>) {
    enum class Pattern {
        SMALL,
        IRREGULAR,
        CONCENTRATED,
        REGULAR,
    }

    val size = inputs.size
    val complete: Int
    val pattern: Pattern
    val bins: List<Int>

    init {
        val dates = IntArray(32)
        val weeks = IntArray(5)
        var count = 0
        for (row in inputs) {
            val day = row.center.dayOfMonth
            dates[day]++
            weeks[(day - 1) / 7]++
            if (
                row.history.size >= 6 &&
                    (row.history.size - 6 until row.history.size).none { row.history[it] == 0 }
            )
                count++
        }
        complete = count
        bins = java.util.List.copyOf(weeks.toList())
        pattern =
            when {
                size < 20 -> Pattern.SMALL
                2L * complete < size -> Pattern.IRREGULAR
                dates.max() > size / 2 -> Pattern.CONCENTRATED
                else -> Pattern.REGULAR
            }
    }
}
