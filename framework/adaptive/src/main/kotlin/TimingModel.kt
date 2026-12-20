package io.github.balus13.cacheoncue.adaptive

import java.time.*
import kotlin.math.abs
import kotlin.math.pow

/**
 * One completed account-month. The anchor must be the unadjusted prediction known at issue time.
 */
data class TimingSample(
    val anchor: LocalDateTime,
    val issuedAt: Instant,
    val finalizedAt: Instant,
    val firstVisit: Instant?,
    val changesKnown: Boolean = false,
    val lastChangeBeforeVisit: Instant? = null,
) {
    init {
        require(finalizedAt >= issuedAt)
        if (firstVisit != null) require(firstVisit in issuedAt..finalizedAt)
        if (lastChangeBeforeVisit != null)
            require(changesKnown && firstVisit != null && lastChangeBeforeVisit <= firstVisit)
    }
}

/** Host-supplied snapshot of finalized observations for one stable cohort. */
class TimingHistory<P : Any>(val segment: Segment<P>, records: Map<String, TimingSample>) {
    internal val rows =
        records.values.sortedWith(
            compareBy(
                { it.anchor },
                { it.firstVisit },
                { it.lastChangeBeforeVisit },
                { it.changesKnown },
            )
        )

    init {
        require(records.size <= 100000 && records.keys.none { it.isBlank() })
        for (row in rows) {
            val target = YearMonth.from(row.anchor)
            val end = target.plusMonths(1).atDay(1).atStartOfDay(segment.zone).toInstant()
            require(row.issuedAt <= row.anchor.atZone(segment.zone).toInstant())
            require(row.finalizedAt >= end) { "Close the whole cycle before training" }
            if (row.firstVisit != null)
                require(YearMonth.from(row.firstVisit.atZone(segment.zone)) == target)
        }
    }
}

data class TimingPolicy(
    val budget: Int,
    val hourlyBudget: Int = Int.MAX_VALUE,
    val minimumValue: Double = 0.35,
    val unknownChangeRisk: Double = 0.25,
    val refreshCost: Double = 0.20,
    val refreshAfter: Duration? = Duration.ofHours(24),
    val maxAge: Duration = Duration.ofHours(96),
    val minimumVisits: Int = 6,
    val historyMonths: Int = 4,
    val driftThreshold: Duration = Duration.ofHours(36),
    val maxCorrection: Duration = Duration.ofDays(5),
    val window: Duration = Duration.ofMinutes(5),
    val leads: List<Duration> =
        listOf(
            Duration.ofMinutes(10),
            Duration.ofHours(2),
            Duration.ofHours(12),
            Duration.ofHours(23),
            Duration.ofHours(36),
            Duration.ofHours(48),
            Duration.ofHours(72),
        ),
    val allowedHours: Set<Int> = (0..23).toSet(),
) {
    companion object {
        /** Favor fresh first reads while still charging for work that is unlikely to help. */
        fun coverage(budget: Int) =
            TimingPolicy(budget = budget, minimumValue = 0.10, refreshCost = 0.03)
    }

    init {
        require(hourlyBudget >= 0 && budget >= 0 && minimumVisits > 0 && historyMonths in 1..24)
        require(listOf(minimumValue, unknownChangeRisk, refreshCost).all { it in 0.0..1.0 })
        require(maxAge > Duration.ZERO && (refreshAfter == null || refreshAfter > Duration.ZERO))
        require(maxCorrection in Duration.ZERO..Duration.ofDays(14))
        require(driftThreshold in Duration.ofMinutes(1)..Duration.ofDays(30))
        require(window in Duration.ofSeconds(1)..Duration.ofHours(1))
        require(leads.size in 1..32 && leads.all { it >= window && it <= Duration.ofDays(30) })
        require(allowedHours.isNotEmpty() && allowedHours.all { it in 0..23 })
    }
}

data class WindowScore(
    val lead: Duration,
    val coverage: Double,
    val changeRisk: Double,
    val freshProbability: Double,
    val refreshProbability: Double,
    val value: Double,
)

internal data class TimingFit(
    val correction: Duration,
    val drift: Boolean,
    val observations: Int,
    val visits: Int,
    val scores: List<WindowScore>,
)

internal object TimingModel {
    private fun median(values: List<Long>): Long {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }

    fun fit(
        history: TimingHistory<*>,
        cutoff: Instant,
        month: YearMonth,
        policy: TimingPolicy,
        boundedCorrection: Duration? = null,
    ): TimingFit {
        val zone = history.segment.zone
        val start = month.minusMonths(policy.historyMonths.toLong())
        val rows =
            history.rows.filter {
                it.finalizedAt <= cutoff &&
                    YearMonth.from(it.anchor) >= start &&
                    YearMonth.from(it.anchor) < month
            }
        fun offset(row: TimingSample) =
            row.firstVisit?.let {
                Duration.between(row.anchor.atZone(zone).toInstant(), it).toMillis()
            }
        val latest = rows.maxOfOrNull { YearMonth.from(it.anchor) }
        val (recent, older) = rows.partition { YearMonth.from(it.anchor) == latest }
        val a = recent.mapNotNull(::offset)
        val b = older.mapNotNull(::offset)
        val drift =
            a.size >= policy.minimumVisits &&
                b.size >= policy.minimumVisits &&
                abs(median(a) - median(b)) >= policy.driftThreshold.toMillis()
        val evidence = if (drift) recent else rows
        val visits = evidence.mapNotNull(::offset)
        val correction =
            boundedCorrection
                ?: if (visits.size < policy.minimumVisits) Duration.ZERO
                else {
                    val limit = policy.maxCorrection.toMillis()
                    Duration.ofMillis(
                        median(if (a.size >= policy.minimumVisits) a else visits)
                            .coerceIn(-limit, limit)
                    )
                }
        val scores =
            policy.leads.distinct().map { lead ->
                var total = 0.0
                var covered = 0.0
                var changed = 0.0
                var refresh = 0.0
                for (row in evidence) {
                    val weight =
                        0.5.pow(
                            Math.toIntExact(
                                month.proleptic() - YearMonth.from(row.anchor).proleptic() - 1
                            )
                        )
                    total += weight
                    val visit = row.firstVisit ?: continue
                    val due = row.anchor.atZone(zone).toInstant().plus(correction).minus(lead)
                    if (
                        due < row.issuedAt ||
                            due > visit ||
                            Duration.between(due, visit) > policy.maxAge
                    )
                        continue
                    val risk =
                        when {
                            !row.changesKnown -> policy.unknownChangeRisk
                            row.lastChangeBeforeVisit?.let { it > due } == true -> 1.0
                            else -> 0.0
                        }
                    covered += weight
                    changed += weight * risk
                    if (policy.refreshAfter?.let { Duration.between(due, visit) >= it } == true)
                        refresh += weight * (1 - risk)
                }
                // A small prior favors one-day preparation until observations accumulate.
                val prior = (policy.minimumVisits - evidence.size).coerceAtLeast(0).toDouble()
                val priorCoverage =
                    when {
                        lead > policy.maxAge -> 0.0
                        lead >= Duration.ofHours(12) -> 0.8
                        else -> 0.5
                    }
                total += prior
                covered += prior * priorCoverage
                changed += prior * priorCoverage * policy.unknownChangeRisk
                val probability = (covered - changed) / total
                val refreshProbability = refresh / total
                WindowScore(
                    lead,
                    covered / total,
                    if (covered > 0) changed / covered else policy.unknownChangeRisk,
                    probability,
                    refreshProbability,
                    probability - policy.refreshCost * refreshProbability,
                )
            }
        return TimingFit(correction, drift, evidence.size, visits.size, scores)
    }

    private fun YearMonth.proleptic() = year * 12L + monthValue
}
