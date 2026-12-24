package io.github.balus13.cacheoncue.prediction

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Compare both strategies on the same shortlist while serving only baseline windows. */
class StrategyShadow(
    val group: String, val month: YearMonth, val zone: ZoneId,
    inputs: List<PairedWindows.Input>, history: Iterable<Report>,
) {
    enum class Strategy { BASELINE, PAIRED, ADAPTIVE }

    class Report internal constructor(
        val profile: CohortProfile, val paired: WindowShadow.Result,
        val adaptive: WindowShadow.Result, val strategy: Strategy,
    ) {
        val selectedHits: Int get() = when (strategy) {
            Strategy.BASELINE -> paired.baselineHits
            Strategy.PAIRED -> paired.proposedHits
            Strategy.ADAPTIVE -> adaptive.proposedHits
        }

        init {
            require(paired.month == adaptive.month && paired.zone == adaptive.zone &&
                paired.group == adaptive.group && paired.knownAt == adaptive.knownAt &&
                paired.baselineHits == adaptive.baselineHits)
            for (r in listOf(paired, adaptive)) {
                require(r.loads == profile.size && r.baselineHits in 0..r.loads &&
                    r.wins in 0..r.loads-r.baselineHits && r.losses in 0..r.baselineHits)
                require(r.knownAt >= r.month.plusMonths(1).atDay(1).atStartOfDay(r.zone).toInstant())
            }
        }
    }

    val profile = CohortProfile(inputs)
    private val adaptive = RiskShadow(group, month, zone, inputs, RiskShadow.Mode.ADAPTIVE)
    val baseline: List<PairedWindows.Window> get() = adaptive.baseline
    private val paired = WindowShadow(group, month, zone, inputs, PeakWindows.peak(baseline))
    val strategy: Strategy

    init {
        val cutoff = month.atDay(1).atStartOfDay(zone).toInstant()
        val prior = mutableMapOf<YearMonth, Report>()
        for (report in history) {
            val r = report.paired
            if (r.group != group || r.zone != zone || r.knownAt > cutoff ||
                r.month !in month.minusMonths(3)..month.minusMonths(1)) continue
            require(prior.put(r.month, report) == null) { "Duplicate group month" }
        }
        val recent = prior.toSortedMap().values.toList()
        strategy = decide(recent)
    }

    private fun decide(recent: List<Report>): Strategy {
        if (profile.pattern == CohortProfile.Pattern.SMALL || recent.size < 3 ||
            recent.any { it.profile.pattern == CohortProfile.Pattern.SMALL }) return Strategy.BASELINE
        fun gain(results: List<WindowShadow.Result>): Long {
            val net = results.map { it.wins.toLong() - it.losses }
            return if (net.last() >= 0 && net.count { it > 0 } >= 2) net.sum() else 0L
        }
        val a = gain(recent.map { it.adaptive })
        val p = if (profile.pattern == CohortProfile.Pattern.IRREGULAR) 0L else gain(recent.map { it.paired })
        return when {
            p > 0 && p > a -> Strategy.PAIRED
            a > 0 -> Strategy.ADAPTIVE
            else -> Strategy.BASELINE
        }
    }

    /** One finalized report per month, including months without a recommendation. */
    fun score(actualDays: List<Int>, knownAt: Instant): Report = Report(
        profile, paired.score(actualDays, knownAt), adaptive.score(actualDays, knownAt), strategy,
    )
}
