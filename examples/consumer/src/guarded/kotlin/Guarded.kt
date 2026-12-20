import io.github.balus13.cacheoncue.adaptive.*
import java.time.*

fun main() {
    val now = Instant.parse("2028-04-01T00:00:00Z")
    val anchor = LocalDateTime.parse("2028-04-12T12:00")
    val segment = Segment("inventory", ZoneOffset.UTC, "regular")
    val raw = anchor.minusMonths(1)
    val sample =
        TimingSample(raw, now.minus(Duration.ofDays(31)), now, raw.toInstant(ZoneOffset.UTC), true)
    val snapshot = TimingHistory(segment, (1..20).associate { it.toString() to sample })
    val planner = GuardedPlanner<Int>({ _, _, _, _ -> snapshot }) { "inventory" }
    val batch = List(3) { GuardedRequest(it, anchor, segment) }
    val guard = SourceGuard(TimingPolicy(2))
    val replay =
        TrialPair("inventory", now, 100, ProfileOutcome(60, 0, 140), ProfileOutcome(80, 0, 200))
    val prepared = planner.plan(batch, guard, now, replay)
    check(prepared.selection.profile == PrefetchProfile.COVERAGE && prepared.jobs.size == 2)
    val paused = planner.plan(batch, guard, now, replay, online = false)
    check(paused.jobs.isEmpty() && paused.selection.reason == GuardReason.OFFLINE)
    println("PASS automatic profile choice, shared limit and offline fallback")
}
