package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Compare both strategies on the same shortlist while serving only baseline windows. */
class StrategyShadow(
    val group: String,
    val month: YearMonth,
    val zone: ZoneId,
    inputs: List<PairedWindows.Input>,
    history: Iterable<Report>,
) {
    enum class Strategy {
        BASELINE,
        PAIRED,
        ADAPTIVE,
    }

    class Report
    internal constructor(
        val profile: CohortProfile,
        val paired: WindowShadow.Result,
        val adaptive: WindowShadow.Result,
        val strategy: Strategy,
    ) {
        val selectedHits: Int
            get() =
                when (strategy) {
                    Strategy.BASELINE -> paired.baselineHits
                    Strategy.PAIRED -> paired.proposedHits
                    Strategy.ADAPTIVE -> adaptive.proposedHits
                }

        init {
            require(
                paired.month == adaptive.month &&
                    paired.zone == adaptive.zone &&
                    paired.group == adaptive.group &&
                    paired.knownAt == adaptive.knownAt &&
                    paired.baselineHits == adaptive.baselineHits
            )
            for (r in listOf(paired, adaptive)) {
                require(
                    r.loads == profile.size &&
                        r.baselineHits in 0..r.loads &&
                        r.wins in 0..r.loads - r.baselineHits &&
                        r.losses in 0..r.baselineHits
                )
                require(
                    r.knownAt >= r.month.plusMonths(1).atDay(1).atStartOfDay(r.zone).toInstant()
                )
            }
        }
    }

    val profile = CohortProfile(inputs)
    private val adaptive = RiskShadow(group, month, zone, inputs, RiskShadow.Mode.ADAPTIVE)
    val baseline: List<PairedWindows.Window>
        get() = adaptive.baseline

    private val paired = WindowShadow(group, month, zone, inputs, PeakWindows.peak(baseline))
    val strategy: Strategy
    val beforeDrift: Strategy
    val drift: Boolean

    init {
        val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
        val prior = mutableMapOf<YearMonth, Report>()
        for (report in history) {
            val r = report.paired
            if (
                r.group != group ||
                    r.zone != zone ||
                    r.knownAt > cutoff ||
                    r.month !in month.minusMonths(3)..month.minusMonths(1)
            )
                continue
            require(prior.put(r.month, report) == null) { "Duplicate group month" }
        }
        val recent = prior.toSortedMap().values.toList()
        beforeDrift = decide(recent)
        drift =
            recent.size == 3 &&
                profile.size >= 20 &&
                recent.all { it.profile.size >= 20 } &&
                changed(recent.map { it.profile })
        strategy = if (drift) Strategy.BASELINE else beforeDrift
    }

    // Exact cross products keep the 25% boundary deterministic even for large batches.
    private fun changed(previous: List<CohortProfile>): Boolean {
        val total = previous.sumOf { it.size.toLong() }.toBigInteger()
        val current = profile.size.toBigInteger()
        val denominator = current * total
        fun difference(value: Int, prior: Long) =
            (value.toBigInteger() * total - prior.toBigInteger() * current).abs()
        val complete = difference(profile.complete, previous.sumOf { it.complete.toLong() })
        if (complete.shiftLeft(2) >= denominator) return true
        val distance =
            profile.bins.indices.sumOf { i ->
                difference(profile.bins[i], previous.sumOf { it.bins[i].toLong() })
            }
        return distance.shiftLeft(1) >= denominator
    }

    private fun decide(recent: List<Report>): Strategy {
        if (
            profile.pattern == CohortProfile.Pattern.SMALL ||
                recent.size < 3 ||
                recent.any { it.profile.pattern == CohortProfile.Pattern.SMALL }
        )
            return Strategy.BASELINE
        fun gain(results: List<WindowShadow.Result>): Long {
            val net = results.map { it.wins.toLong() - it.losses }
            return if (net.last() >= 0 && net.count { it > 0 } >= 2) net.sum() else 0L
        }
        val a = gain(recent.map { it.adaptive })
        val p =
            if (profile.pattern == CohortProfile.Pattern.IRREGULAR) 0L
            else gain(recent.map { it.paired })
        return when {
            p > 0 && p > a -> Strategy.PAIRED
            a > 0 -> Strategy.ADAPTIVE
            else -> Strategy.BASELINE
        }
    }

    /** Conservative bound on gross first-event losses in this group and month. */
    val lossBound: Int
        get() =
            when (strategy) {
                Strategy.BASELINE -> 0
                Strategy.PAIRED -> paired.shortened
                Strategy.ADAPTIVE -> adaptive.moved / 2
            }

    /** Fall back as a whole before outcomes. Do not spend anticipated gains. */
    fun strategyWithin(maxLosses: Int): Strategy {
        require(maxLosses >= 0)
        return if (lossBound > maxLosses) Strategy.BASELINE else strategy
    }

    fun scoreWithin(actualDays: List<Int>, knownAt: Instant, maxLosses: Int): Report {
        val allowed = strategyWithin(maxLosses)
        return Report(
            profile,
            paired.score(actualDays, knownAt),
            adaptive.score(actualDays, knownAt),
            allowed,
        )
    }

    /** One finalized report per month, including months without a recommendation. */
    fun score(actualDays: List<Int>, knownAt: Instant): Report =
        Report(
            profile,
            paired.score(actualDays, knownAt),
            adaptive.score(actualDays, knownAt),
            strategy,
        )
}
