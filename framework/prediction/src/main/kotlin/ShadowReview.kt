package io.github.balus13.cacheoncue.prediction

import java.time.YearMonth
import java.time.ZoneId

/** Review one group at the start of a target month. Never enables or disables serving. */
object ShadowReview {
    enum class Status {
        LOSS,
        INSUFFICIENT,
        POSITIVE,
    }

    @JvmStatic
    fun evaluate(
        group: String,
        target: YearMonth,
        zone: ZoneId,
        records: Iterable<WindowShadow.Result>,
    ): Status {
        require(group.isNotBlank())
        val cutoff = target.atDay(1).atStartOfDay(zone).toInstant()
        val latest = target.minusMonths(1)
        val recent = mutableMapOf<YearMonth, Long>()
        var empty = false
        for (r in records) {
            if (
                r.group != group ||
                    r.zone != zone ||
                    r.month !in target.minusMonths(3)..latest ||
                    r.knownAt > cutoff
            )
                continue
            require(r.knownAt >= r.month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant())
            require(
                r.baselineHits in 0..r.loads &&
                    r.wins in 0..r.loads - r.baselineHits &&
                    r.losses in 0..r.baselineHits
            )
            require(r.month !in recent) { "Duplicate group month" }
            recent[r.month] = r.wins.toLong() - r.losses
            if (r.loads == 0) empty = true
        }
        if ((recent[latest] ?: 0L) < 0) return Status.LOSS
        if (empty || recent.size < 3) return Status.INSUFFICIENT
        val total = recent.values.sum()
        return when {
            total < 0 -> Status.LOSS
            total > 0 -> Status.POSITIVE
            else -> Status.INSUFFICIENT
        }
    }
}
