# Control source traffic

This private v0.16 evaluation adds two opt-in controls. Existing applications keep their prior behavior. Start with demand-only reads if source capacity is uncertain.

## Decide before planning

`SourceGuard.chooseWithinTraffic` applies the existing freshness, age, availability and quality checks. Supply a demand-only call count from the same source, closed period and read trace as the two profiles. Count background calls and unused preparations. The host must establish that the traces match. A missing baseline selects DEMAND. The default permits no extra calls. A value of 500 basis points permits a 5% increase rounded down. The guard excludes expensive profiles before applying the switching margin. This compares past outcomes and cannot guarantee future totals. Keep repeat-read checks in the [monthly decision](automatic.md) and honor a DEMAND veto.

## Charge at dispatch

Share a single [DispatchBudget](../framework/adaptive/src/main/kotlin/TrafficGuard.kt) across all concurrent batches for one source and time interval. Use a stable key, a stable source mapping and a trusted clock. Pass the profile that generated the jobs. Discard jobs when that profile changes.

```kotlin
val budget = DispatchBudget<String>("west", start, end, 120_000, 12_000) { sourceOf(it) }
val selection = guard.chooseWithinTraffic(cutoff, trial, demandCalls, extraBasisPoints = 500)

// Inside a suspending worker, after checking current source health
if (budget.claim(job, clock.instant(), selection.profile) == Admission.ACCEPTED) {
    cache.prepare(job)
}
```

The cycle and job windows include their start and exclude their end. The hourly quota uses the actual UTC dispatch hour. One accepted key consumes one slot for the cycle, including on failure or cancellation. A rejected key consumes nothing. Simultaneous claims are serialized. The first eligible jobs win, so submit higher-value work first. Use this gate for single-preparation policies only. A second tier for the same key would be rejected. Memory grows with admitted keys and occupied hours. Drop the budget after the cycle drains.

The gate limits speculative dispatches only. Leave room for misses, retries and background work in the [scheduler](scheduler.md). It is local to a JVM and loses its state on restart. Use one owner or pre-partition quotas across workers. After loss of state, suspend speculation until the next interval or restore usage externally. Never give each replica the full allowance.

## Four million synthetic keys

The [paired study](../verification/traffic/bounded.csv) reuses the [v0.15 workload](readiness.md). Both control arms match the archived rows exactly. The new experimental arm admits only sources with immediate invalidation and stable forecasts choosing a ten-minute lead. Each source gets 120,000 preparations per cycle and 12,000 per hour across batches. These are experiment settings. The arm exercises dispatch limits directly, independently of the historical profile selector.

| Policy | Fresh cached opens | Stale opens | Blocking calls | All calls | Maximum source-hour |
|---|---:|---:|---:|---:|---:|
| Demand with SWR | 0% | 0 | 4,457,791 | 8,000,000 | 46,755 |
| Adaptive coverage | 87.55% | 213,557 | 742,215 | 11,090,224 | 49,238 |
| Bounded | 12% | 0 | 3,977,791 | 8,262,394 | 47,710 |

Bounded dispatch avoided 480,000 blocking calls against demand at a cost of 262,394 additional source calls. Stale repeat reads still occurred 342,478 times. All synthetic accounts visited. A separate regression test gives only half the accounts a visit and shifts arrivals four days early. The guard rejects both speculative profiles when they cost more than the demand baseline. The results do not establish a universally optimal limit.

## Real stores on loopback

[Raw data](../verification/traffic/stack.csv) covers a single warmed demo key in Spring Boot, PostgreSQL and Redis on a shared Linux host with JDK 21. For each mode the driver schedules 30 then 120 HTTP reads per second for five seconds each, stops Redis, repeats, restarts Redis and repeats again. Health checks and warmup reads occur outside measurement windows. The driver uses 16 workers, one HTTP connection per request and a five-second socket timeout. Queue delay starts at scheduled arrival and ends at worker start. Scheduled latency includes that delay. Percentiles use nearest ranks.

All 4,500 measured reads matched the warmed snapshot. During the outage 1,500 reads used PostgreSQL. The other 3,000 used Redis with 3,000 accepted Redis connections, excluding the monitor. No measured request triggered a source load, error or timeout. The PostgreSQL log recorded six authorized sessions per application process. Short samples include scheduling noise and JVM warmup. They do not measure continuous availability during transitions or production capacity.

With `cacheoncue.revision-reuse=250ms`, 2,131 of 2,250 reads reused revision metadata. The default is zero. Reuse can delay visibility of remote writes for up to the configured window, even during database loss. Keep strict mode where the latest revision must be verified. The maximum is five minutes. Redis uses plain RESP with authentication. Isolate the connection on loopback or use an encrypted tunnel. A separate storage adapter is advisable before extrapolating per-operation socket costs to high concurrency.

## Recovery and retention

The [storage probe](../framework/storage/src/test/kotlin/DistributedProbe.kt) leaves a writer unsealed after a durable append. A replacement JVM encounters a simulated exhausted one-connection pool. Neither work nor finalization may proceed. After capacity returns the replacement replays the same event ID, seals the writer and resumes processing. The test checks one committed result after database restart. For a missing writer, alert on overdue closure, recover the original logical writer and reconcile its feed before sealing. Never mark a missing feed complete just to unblock a cycle.

Before retiring a cycle, stop workers, verify all writer closures, all shard counts and the committed profile, and export the manifest and evidence required by the operator. Verify the backup in isolation. Remove expired event rows under the site's retention policy using the exact cycle ID after checking scope, source, zone and month. Preserve the sealed cycle and counts to prevent reopening it. Validate remaining totals and log the operation. The framework performs no automatic deletion.

## Reproduce

```sh
./gradlew :cacheoncue-observability:boundedStudy -PstudyUsers=4000000
cmp build/bounded.csv verification/traffic/bounded.csv
python3 scripts/traffic_report.py --archive
./gradlew :cacheoncue-adaptive:test :cacheoncue-spring-boot4-starter:test
./gradlew :cacheoncue-storage:verifyStorage publish
./gradlew -p examples/spring clean installDist
python3 integration/probe.py --stack-full
```

Use the pinned Linux fixtures prepared by the verification workflow and an unprivileged account. The Gradle publish task writes to the local build directory. The last command writes build/stack.csv. CI runs a shorter stack probe on JDK 21 and checks the small replay on both supported JDKs. The remaining candidate review covers API compatibility, migration notes and independent clean builds.
