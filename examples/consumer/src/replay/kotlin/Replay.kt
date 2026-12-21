import io.github.balus13.cacheoncue.adaptive.*
import java.time.*
import kotlinx.coroutines.runBlocking

fun main(): Unit = runBlocking {
    val segment = Segment("inventory", ZoneOffset.UTC, "occasional")
    val issue = Instant.parse("2028-04-01T00:00:00Z")
    val end = Instant.parse("2028-05-01T00:00:00Z")
    val anchor = LocalDateTime.parse("2028-04-12T10:00")
    val previous = anchor.minusMonths(1)
    val history =
        TimingHistory(
            segment,
            (1..100).associate { id ->
                "token-$id" to
                    TimingSample(
                        previous,
                        issue.minus(Duration.ofDays(31)),
                        issue,
                        if (id <= 20) previous.toInstant(ZoneOffset.UTC) else null,
                        true,
                    )
            },
        )
    val requests = (1..100).map { TimingRequest(it, anchor, history) }
    val events = (1..100).map { ReplayEvent(it, anchor.toInstant(ZoneOffset.UTC), ReplayKind.OPEN) }
    val guard = SourceGuard(TimingPolicy(100))
    val replay = PairedReplay<Int>({ "inventory" })
    val result = replay.evaluate(requests, events, guard.policy, end, push = true)
    val next = guard.choose(end, result.trial)
    check(next.profile == PrefetchProfile.COVERAGE)
    check(result.economy.foreground == 100 && result.coverage.openings.fresh == 100)
    println("PASS paired replay, 100 synthetic openings and a next-cycle profile")
}
