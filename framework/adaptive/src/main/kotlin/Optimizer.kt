package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.prediction.Estimate
import java.time.*
import java.util.Collections
import kotlin.math.abs

data class ModelScore(
    val method: Estimate,
    val samples: Int,
    val exact: Int,
    val withinOneDay: Int,
    val absoluteErrorDays: Long,
) {
    val meanAbsoluteError: Double?
        get() = if (samples == 0) null else absoluteErrorDays.toDouble() / samples
}

data class Evidence(val scores: List<ModelScore>, val drift: Boolean, val incumbent: Estimate)

fun interface ModelSelector {
    fun select(evidence: Evidence): Estimate
}

class MinimumError(private val marginDays: Double = 0.15) : ModelSelector {
    init {
        require(marginDays.isFinite() && marginDays >= 0)
    }

    override fun select(evidence: Evidence): Estimate {
        val current = evidence.scores.first { it.method == evidence.incumbent }
        val best = evidence.scores.minBy { it.absoluteErrorDays }
        val gain = current.absoluteErrorDays - best.absoluteErrorDays
        return if (gain > 0 && gain >= marginDays * current.samples) best.method else current.method
    }
}

data class Policy(
    val minVisits: Int = 6,
    val recentVisits: Int = 6,
    val driftDays: Double = 1.0,
    val maxAdjustmentDays: Int = 2,
    val hotLifetimeDays: Int = 3,
    val backingLifetimeDays: Int = 4,
    val callCost: Int = 10,
    val correctionToleranceDays: Int = 1,
) {
    init {
        require(correctionToleranceDays in 0..7)
        require(minVisits >= 1 && recentVisits >= minVisits && recentVisits <= 100000)
        require(driftDays.isFinite() && driftDays > 0 && maxAdjustmentDays in 0..7)
        require(hotLifetimeDays in 1..31 && backingLifetimeDays in 1..31 && callCost in 0..100)
    }
}

enum class Reason {
    COLD_START,
    RETAINED,
    SWITCHED,
    DRIFT,
    DATE_ADJUSTED,
    WITHIN_TOLERANCE,
    MONTH_CLAMP,
    INSUFFICIENT_VISITS,
}

data class Explanation(
    val reasons: Set<Reason>,
    val knownOutcomes: Int,
    val observedVisits: Int,
    val scoredVisits: Int,
    val previousWithinOneDay: Int,
    val previousMisses: Int,
    val scores: List<ModelScore>,
    val incumbent: Estimate,
    val driftMagnitude: Double?,
    val adjustmentDays: Int,
)

class Decision<P : Any>
internal constructor(
    val candidates: Candidates<P>,
    val method: Estimate,
    val date: LocalDate,
    val explanation: Explanation,
    internal val distribution: List<Int?>,
    internal val policy: Policy,
)

class AdaptiveOptimizer(
    private val policy: Policy = Policy(),
    private val selector: ModelSelector = MinimumError(),
) {
    fun <P : Any> decide(candidates: Candidates<P>, feedback: Feedback<P>): Decision<P> {
        require(feedback.segment == candidates.segment)
        val known = feedback.snapshot(candidates.issuedAt)
        val visits = known.filter { it.visit != null }
        val incumbent = known.lastOrNull()?.selected ?: Estimate.MEAN
        val recent = visits.takeLast(policy.recentVisits)
        val prior = visits.dropLast(recent.size).takeLast(policy.recentVisits)
        val driftMagnitude =
            if (prior.size >= policy.recentVisits) {
                val earlier = prior.map { it.error(incumbent) }
                val later = recent.map { it.error(incumbent) }
                maxOf(
                    abs(later.average() - earlier.average()),
                    later.map { abs(it) }.average() - earlier.map { abs(it) }.average(),
                )
            } else null
        val drift = driftMagnitude != null && driftMagnitude >= policy.driftDays
        val sample = if (drift) recent else visits
        val scores =
            Collections.unmodifiableList(
                Estimate.entries.map { model ->
                    val errors = sample.map { it.error(model) }
                    ModelScore(
                        model,
                        errors.size,
                        errors.count { it == 0 },
                        errors.count { abs(it) <= 1 },
                        errors.sumOf { abs(it.toLong()) },
                    )
                }
            )
        val ready = sample.size >= policy.minVisits
        val method =
            if (!ready) Estimate.MEAN else selector.select(Evidence(scores, drift, incumbent))
        val reasons = mutableSetOf<Reason>()
        reasons +=
            when {
                !ready -> Reason.COLD_START
                method != incumbent -> Reason.SWITCHED
                else -> Reason.RETAINED
            }
        if (drift) {
            reasons += Reason.DRIFT
        }
        if (!ready && known.size >= policy.minVisits) {
            reasons += Reason.INSUFFICIENT_VISITS
        }
        val errors = sample.map { it.error(method) }.sorted()
        // Choose the point nearest zero in the interval of sample medians.
        val proposed =
            if (!ready) 0
            else
                0.coerceIn(errors[(errors.size - 1) / 2], errors[errors.size / 2])
                    .coerceIn(-policy.maxAdjustmentDays, policy.maxAdjustmentDays)
        val offset =
            if (proposed != 0 && errors.all { abs(it) <= policy.correctionToleranceDays }) {
                reasons += Reason.WITHIN_TOLERANCE
                0
            } else proposed
        val raw = candidates.dates.getValue(method)
        val day = (raw.dayOfMonth + offset).coerceIn(1, raw.lengthOfMonth())
        val date = raw.withDayOfMonth(day)
        val applied = day - raw.dayOfMonth
        if (applied != offset) {
            reasons += Reason.MONTH_CLAMP
        }
        if (applied != 0) {
            reasons += Reason.DATE_ADJUSTED
        }
        val hits = visits.count { abs(checkNotNull(it.selectedError)) <= 1 }
        val explanation =
            Explanation(
                Collections.unmodifiableSet(reasons),
                known.size,
                visits.size,
                sample.size,
                hits,
                known.size - hits,
                scores,
                incumbent,
                driftMagnitude,
                applied,
            )
        val selectedHistory = if (drift) known.dropWhile { it !== recent.first() } else known
        val distribution = selectedHistory.map { row -> row.errors[method]?.minus(applied) }
        return Decision(candidates, method, date, explanation, distribution, policy)
    }
}
