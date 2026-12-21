package io.github.balus13.cacheoncue.observability

import io.github.balus13.cacheoncue.adaptive.*
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class DecisionMetricsTest {
    @Test
    fun onlyBoundedLabelsAreExposed() {
        val registry = SimpleMeterRegistry()
        try {
            val metrics = DecisionMetrics(registry, "inventory")
            val state =
                ProfileState(
                    "sensitive-route",
                    ZoneOffset.UTC,
                    YearMonth.of(2028, 4),
                    PrefetchProfile.DEMAND,
                    DecisionCause.REPEAT_STALE,
                )
            metrics.committed(state, PrefetchProfile.COVERAGE, null)
            assertEquals(
                1.0,
                registry
                    .get("cacheoncue.decisions")
                    .tag("reason", "repeat_stale")
                    .counter()
                    .count(),
                0.0,
            )
            assertEquals(
                1.0,
                registry.get("cacheoncue.switches").tag("previous", "coverage").counter().count(),
                0.0,
            )
            assertFalse(
                registry.meters.any { it.id.tags.any { tag -> tag.value.contains("sensitive") } }
            )
            assertThrows(IllegalArgumentException::class.java) {
                DecisionMetrics(registry, "unsafe label")
            }
        } finally {
            registry.close()
        }
    }

    @Test
    fun reportSeparatesRepeatStaleness() =
        kotlinx.coroutines.runBlocking {
            val registry = SimpleMeterRegistry()
            try {
                val time = Instant.parse("2028-04-15T09:00:00Z")
                val start = Instant.parse("2028-04-01T00:00:00Z")
                val end = Instant.parse("2028-05-01T00:00:00Z")
                val anchor = LocalDateTime.ofInstant(time, ZoneOffset.UTC)
                val raw = anchor.minusMonths(1)
                val sample =
                    TimingSample(
                        raw,
                        start.minus(Duration.ofDays(31)),
                        start,
                        raw.toInstant(ZoneOffset.UTC),
                        true,
                    )
                val group = Segment("s", ZoneOffset.UTC, "g")
                val history = TimingHistory(group, (1..10).associate { it.toString() to sample })
                val events =
                    listOf(
                        ReplayEvent(1, time, ReplayKind.OPEN),
                        ReplayEvent(1, time.plusSeconds(1), ReplayKind.CHANGE),
                        ReplayEvent(1, time.plusSeconds(2), ReplayKind.READ),
                    )
                val report =
                    PairedReplay<Int>({ "s" })
                        .evaluate(
                            listOf(TimingRequest(1, anchor, history)),
                            events,
                            TimingPolicy(1),
                            end,
                            false,
                        )
                DecisionMetrics(registry, "inventory")
                    .committed(
                        ProfileState(
                            "s",
                            ZoneOffset.UTC,
                            YearMonth.of(2028, 4),
                            PrefetchProfile.DEMAND,
                            DecisionCause.REPEAT_STALE,
                        ),
                        PrefetchProfile.COVERAGE,
                        report,
                    )
                fun count(kind: String) =
                    registry
                        .get("cacheoncue.replay.events")
                        .tag("profile", "coverage")
                        .tag("kind", kind)
                        .counter()
                        .count()
                assertEquals(1.0, count("repeat_stale"), 0.0)
                assertEquals(0.0, count("stale"), 0.0)
                assertEquals(1.0, count("fresh"), 0.0)
            } finally {
                registry.close()
            }
        }
}
