package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.adaptive.*
import io.micrometer.core.instrument.MeterRegistry

/** One bounded logical label per deployment. Never put keys or cohort names in tags. */
class DecisionMetrics(private val registry: MeterRegistry, private val cache: String) :
    DecisionObserver {
    init {
        require(cache.matches(Regex("[a-zA-Z][a-zA-Z0-9_-]{0,47}")))
    }

    override fun committed(state: ProfileState, previous: PrefetchProfile, report: ReplayReport?) {
        val selected = state.profile.name.lowercase()
        registry
            .counter(
                "cacheoncue.decisions",
                "cache",
                cache,
                "profile",
                selected,
                "reason",
                state.cause.name.lowercase(),
            )
            .increment()
        if (previous != state.profile)
            registry
                .counter(
                    "cacheoncue.switches",
                    "cache",
                    cache,
                    "previous",
                    previous.name.lowercase(),
                    "profile",
                    selected,
                )
                .increment()
        if (report == null) return
        val visits = report.trial?.visits ?: 0
        fun arm(profile: String, c: ReplayCounts) {
            fun count(kind: String, n: Int) {
                registry
                    .counter(
                        "cacheoncue.replay.events",
                        "cache",
                        cache,
                        "profile",
                        profile,
                        "kind",
                        kind,
                    )
                    .increment(n.toDouble())
            }
            count("open", visits)
            count("fresh", c.openings.fresh)
            count("stale", c.openings.stale)
            count("repeat", c.reads - visits)
            count("repeat_stale", c.staleReads - c.openings.stale)
            count("calls", c.openings.calls)
        }
        arm("economy", report.economy)
        arm("coverage", report.coverage)
    }
}
