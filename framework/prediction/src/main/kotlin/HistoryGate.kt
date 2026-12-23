package io.github.balus13.cacheoncue.prediction

import java.time.*

/** One finalized comparison on identical candidates, load budget and timing policy. */
class HistoryComparison(
    val month: YearMonth,
    val knownAt: Instant,
    val loads: Int,
    val regularHits: Int,
    val recentHits: Int,
) {
    init {
        require(regularHits in 0..loads && recentHits in 0..loads)
    }
}

/** Opt-in choice between planByHistory and planByRecentHistory for one source and zone. */
object HistoryGate {
    fun preferRecent(
        month: YearMonth,
        zone: ZoneId,
        comparisons: Iterable<HistoryComparison>,
    ): Boolean {
        val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
        val periods = month.minusMonths(3)..month.minusMonths(1)
        val seen = mutableSetOf<YearMonth>()
        var gain = 0L
        var wins = 0
        for (row in comparisons) {
            if (row.month !in periods || row.knownAt > cutoff) continue
            require(row.knownAt >= row.month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
            require(seen.add(row.month)) { "Duplicate comparison month" }
            gain += row.recentHits - row.regularHits
            if (row.recentHits > row.regularHits) wins++
        }
        return wins >= 2 && gain >= 2
    }
}
