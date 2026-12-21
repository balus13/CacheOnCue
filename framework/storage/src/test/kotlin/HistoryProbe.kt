package io.github.balus13.cacheoncue.storage

import io.github.balus13.cacheoncue.adaptive.*
import java.time.*
import javax.sql.DataSource

internal fun checkHistory(pool: DataSource, stage: String) {
    val store = PostgresHistory(pool, "trial")
    val group = Segment("east", ZoneOffset.UTC, "regular")
    val cutoff = Instant.parse("2028-03-01T00:00:00Z")
    val month = YearMonth.of(2028, 2)
    val anchor = month.atDay(20).atTime(9, 0, 0, 123456789)
    val visit = anchor.plusDays(1).toInstant(ZoneOffset.UTC)
    val sample =
        TimingSample(
            anchor,
            cutoff.minusSeconds(29 * 86400L),
            cutoff,
            visit,
            true,
            visit.minusSeconds(1800),
        )
    val rows = (1..10).associate { "opaque-$it" to sample }
    val planner = GuardedPlanner<Int>(store) { "east" }
    fun plan() =
        planner.plan(
            listOf(GuardedRequest(1, anchor.plusMonths(1), group)),
            SourceGuard(TimingPolicy(1)),
            cutoff,
            TrialPair("east", cutoff, 100, ProfileOutcome(50, 1, 100), ProfileOutcome(90, 0, 180)),
        )
    val profiles = PostgresProfiles(pool, "trial")
    val decision =
        ProfileState(
            "east",
            ZoneOffset.UTC,
            month,
            PrefetchProfile.COVERAGE,
            DecisionCause.SELECTED,
        )
    when (stage) {
        "plan" -> {
            store.initialize()
            store.initialize()
            profiles.initialize()
            profiles.initialize()
            val writes =
                (1..4).map {
                    java.util.concurrent.CompletableFuture.supplyAsync {
                        profiles.advance(decision)
                    }
                }
            check(writes.count { it.join() } == 1)
            check(!profiles.advance(decision.copy(profile = PrefetchProfile.DEMAND)))
            check(!profiles.advance(decision.copy(cycle = month.minusMonths(1))))
            check(PostgresProfiles(pool, "other").latest("east", ZoneOffset.UTC) == null)
            check(profiles.latest("west", ZoneOffset.UTC) == null)
            check(profiles.latest("east", ZoneOffset.ofHours(1)) == null)
            store.save(group, month, rows, cutoff)
            store.save(group, month, rows.toList().reversed().toMap(), cutoff)
            check(
                runCatching { store.save(group, month, rows.minus("opaque-1"), cutoff) }
                    .exceptionOrNull() is IllegalStateException
            )
            check(store.load(group, month.plusMonths(1), 1, cutoff.minusNanos(1)) == null)
            check(
                PostgresHistory(pool, "second").load(group, month.plusMonths(1), 1, cutoff) == null
            )
            check(store.load(group.copy(group = "other"), month.plusMonths(1), 1, cutoff) == null)
            check(store.load(group, month.plusMonths(2), 1, cutoff) == null)
            check(plan().jobs.single().due == visit.plusSeconds(29 * 86400L - 600))
        }
        "pg-down" -> check(plan().selection.reason == GuardReason.HISTORY_FAILURE)
        "race" -> {
            check(profiles.latest("east", ZoneOffset.UTC) == decision)
            val rollback =
                decision.copy(
                    cycle = month.plusMonths(1),
                    profile = PrefetchProfile.DEMAND,
                    cause = DecisionCause.REPEAT_STALE,
                )
            check(profiles.advance(rollback))
            check(profiles.latest("east", ZoneOffset.UTC) == rollback)
            val restored = plan().plans.single()
            check(restored.observations == 10 && restored.correction == Duration.ofDays(1))
            check(restored.job!!.due == visit.plusSeconds(29 * 86400L - 600))
            check(store.pruneBefore(group, month) == 0)
            check(store.pruneBefore(group, month.plusMonths(1)) == 1)
            check(plan().selection.reason == GuardReason.MISSING_HISTORY)
        }
        else -> return
    }
    println("PASS history $stage")
}
