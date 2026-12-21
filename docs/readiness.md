# Readiness review for v0.15.0

Private evaluation. The [measurements](../verification/readiness/report.md) describe two different workloads. Neither establishes an end-user service level. No customer data or production traffic is included.

## What changed for a reader

Adaptive timing raised fresh cached opens from 68.96% with fixed preparation to 87.55%. The highest individual source-hour fell from 103,743 to 49,238 calls. Against demand-only SWR, adaptive timing reduced blocking calls by 83.4% but increased total traffic by 38.6%. It also served stale versions on 5.34% of opens, all on sources without push. Use the demand baseline for a constrained source until its own replay passes the freshness and traffic limits.

During the fault, source seven's median window p99 rose from 28.61 ms to 160.41 ms and returned to 29.04 ms. The other six medians stayed within 1 ms of their respective initial values. This observation covers one short shared-host run.

## Reproduce

Use JDK 17 or 21 and Python 3. Run from the repository root.

```sh
./gradlew readinessReport
cmp verification/readiness/smoke.csv build/readiness/population.csv
python3 scripts/readiness.py verification/readiness --verify
python3 scripts/test_readiness.py
./gradlew readinessReport -PstudyUsers=4000000 -PsoakSeconds=10 -PsoakWindows=30
cmp verification/readiness/population.csv build/readiness/population.csv
```

The last two commands are optional. The default run uses 14,003 keys and three one-second windows after warmup. Each run replaces the files under build/readiness. CI checks the small deterministic output and revalidates the archived full report. Timing varies with the host. The archive was measured on a shared Linux runner with OpenJDK 21, Kotlin 2.1.21 targeting JVM 17, a 512 MiB heap limit and four JVM-visible processors. The drivers were run directly using the same in-memory implementation as the Gradle tasks. Other builds overlapped part of the latency test.

## Population experiment

[PopulationStudy](../framework/observability/src/test/kotlin/PopulationStudy.kt) partitions IDs by remainder modulo seven. A bitmap checks each key exactly once before policy replay. Four million distinct accounts each open once and read again at +5 and +25 minutes, giving 12 million reads per policy. Each source runs independent cold batches of up to 1,000 keys with 1,000 backing entries and 128 hot entries. The results do not measure four million simultaneous clients or resident snapshots.

A separate April history contains 128 samples per source and timing band. Schedules are frozen before generating May outcomes. Anchors span ten days. Half the keys have uniform minute offsets within five minutes of the anchor and the rest within 36 hours. A change one hour before opening has probability 10% through 40% in steps of five percentage points by source. A second change occurs at +12 minutes with probability 20%. Odd sources immediately invalidate on changes. Even sources provide no signal. Equal timestamps process changes, preparations, opens and repeat reads in that order.

| Policy | Preparation | Read policy |
|---|---|---|
| TTL | None | Expire after 15 minutes |
| SWR | None | Serve up to 96 hours, refresh after 15 minutes |
| FIXED | 24 hours before anchor | Same as SWR |
| ADAPTIVE | TimingPolicy.coverage with a batch budget equal to its size | Same as SWR |

The adaptive arm tests the timing planner directly. It bypasses the production guard and imposes no shared hourly quota. Each user visits, which favors preloading. The replay uses a logical UTC clock and immediate source responses. Background work completes inline before the next event. All preparations count even when they occur after an early arrival. A fresh cached open requires a cache hit with the current version. Stale responses include reads that initiate refresh. Blocking calls count misses across all three reads. Hourly counts combine batches per source. Inspect [per-source totals](../verification/readiness/population.csv) before choosing a policy.

## Slowdown and recovery

[SourceSoak](../framework/observability/src/test/kotlin/SourceSoak.kt) keeps seven caches alive across all windows. Each has 16 coroutine clients, eight concurrent loads, 1,024 backing entries, 256 hot entries and 60-second expiry without refresh. Eighty percent of draws target 256 keys and the rest target 3,840 other keys. Source delays are 2 to 14 ms. Source seven switches to 80 ms during the middle third. Every response is checked against its key. This workload does not use prefetch.

After two seconds of warmup, each ten-second window drains its outstanding reads. Elapsed time includes drain and excludes sorting and reporting. Latency covers the cache call including any wait for a load. Exact nearest ranks use monotonic nanoseconds. [Raw windows](../verification/readiness/soak.csv) include maxima and shared JVM heap samples. Window percentiles cannot be averaged into a global percentile. Closed-loop clients slow down as responses get slower, so the run cannot establish open-loop capacity, memory stability over days or fault isolation between processes.

## Architecture review and remaining gates

| Area | Evidence and risk | Required before recommending a candidate |
|---|---|---|
| Freshness and load | A timing policy can trade extra source calls for fewer waits. Missing push signals allow outdated first responses. | Replay missed visits and drift under explicit hourly limits. Demonstrate fallback to demand when the [guard](guarded.md) rejects a policy. Separate stale opens from repeat reads. |
| End-to-end I/O | [TieredCache](../framework/storage/src/main/kotlin/TieredCache.kt) checks PostgreSQL metadata even on hot hits by default. [RedisSnapshots](../framework/storage/src/main/kotlin/RedisSnapshots.kt) opens and authenticates a plain socket per operation. | Run the Spring demo at fixed arrival rates with both stores, record queueing, connection counts, timeouts and recovery after Redis loss. Document the private transport boundary. Compare revision reuse with strict reads. |
| Distributed learning | [DistributedCycle](../framework/adaptive/src/main/kotlin/DistributedCycle.kt) waits for every writer and holds one database connection per active shard. Raw events persist. | Exercise a lost writer and replacement under pool pressure. Verify no partial promotion, bounded recovery and an operator retention procedure. |
| API and packaging | The study adds test drivers without changing the runtime contract. Current checks cover JVM signatures and local consumers. | Freeze the supported API, review upgrade notes, rebuild twice from clean checkouts, compare archives and test both supported JDKs before tagging. |

The next private stabilization pass should close these gates or narrow the supported operating envelope explicitly. Any public distribution requires a separate decision.
