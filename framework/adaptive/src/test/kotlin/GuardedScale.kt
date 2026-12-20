package io.github.balus13.cacheoncue.adaptive

import java.time.*

/** Stream bounded, independently budgeted shards. No network or production traffic. */
fun main() {
    val cutoff = Instant.parse("2028-04-02T00:00:00Z")
    val anchor = LocalDateTime.parse("2028-04-15T10:00")
    val trial =
        TrialPair("0", cutoff, 1000, ProfileOutcome(620, 2, 1300), ProfileOutcome(800, 3, 1800))
    val guard = SourceGuard(TimingPolicy(300, hourlyBudget = 160))
    val start = System.nanoTime()
    var accepted = 0
    var skipped = 0
    var offline = 0
    val totals = IntArray(7)
    val groups = mutableSetOf<Segment<String>>()
    val reader = HistoryReader { group, _, _, _ ->
        val raw = anchor.minusMonths(1)
        val visit = raw.atZone(group.zone).toInstant()
        val row =
            TimingSample(
                raw,
                visit.minusSeconds(86400 * 10),
                cutoff,
                visit,
                true,
                visit.minusSeconds(1800),
            )
        TimingHistory(group, (1..12).associate { it.toString() to row })
    }
    val planner = GuardedPlanner<Int>(reader) { ((it / 1000) % 7).toString() }
    repeat(4000) { shard ->
        val source = shard % 7
        val segment = Segment(source.toString(), ZoneOffset.ofHours(2 + shard % 11), "regular")
        groups.add(segment)
        val batch = List(1000) { GuardedRequest(shard * 1000 + it, anchor, segment) }
        val down = source == 3 && shard in 1000..1999
        val result =
            planner.plan(
                batch,
                guard,
                cutoff,
                trial.copy(source = source.toString()),
                online = !down,
            )
        if (down) {
            check(result.jobs.isEmpty() && result.selection.reason == GuardReason.OFFLINE)
            offline += 1000
        } else {
            check(result.selection.profile == PrefetchProfile.COVERAGE)
            check(result.plans.size == 1000 && result.jobs.size == 160)
            check(result.jobs.all { it.key / 1000 == shard })
            accepted += result.jobs.size
            totals[source] += result.jobs.size
            skipped += 1000 - result.jobs.size
        }
    }
    check(totals.all { it > 0 } && groups.size == 77 && accepted + skipped + offline == 4000000)
    println(
        "PASS 4000000 requests, 7 sources, 11 offsets, admitted=$accepted, skipped=$skipped, offline=$offline, elapsedMs=" +
            (System.nanoTime() - start) / 1000000
    )
}
