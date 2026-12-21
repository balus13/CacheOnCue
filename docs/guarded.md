# Guarded preparation

The v0.10 development API adds an optional layer around the [timing planner](prefetch.md). Start with the [standalone example](../examples/consumer/src/guarded/kotlin/Guarded.kt). The existing planner remains usable without a JDBC driver or profile selection.

## Close each month once

Use a host-managed PostgreSQL DataSource and a separate namespace for each tenant and model version. Set connection, socket and statement timeouts. Run blocking methods on an IO executor. Call `PostgresHistory.initialize()` with migration privileges once, then use a restricted role for normal operations.

```kotlin
val history = PostgresHistory(pool, "inventory-v1")
history.initialize()
history.save(segment, closedMonth, records, cutoff)
val planner = GuardedPlanner<Long>(history) { key -> sourceFor(key) }
val batch = planner.plan(requests, guard, cutoff, trial, previousProfile, online)
```

Each record needs an opaque account-month token and the uncorrected anchor known at issue time. Keep tokens free of customer identifiers. Supply complete, finalized months. Record confirmed absence explicitly and omit missing telemetry. The database stores a versioned binary payload per namespace, source, zone, group and month. The single-statement write accepts an identical retry in any map order. A different payload for a closed month throws an exception. Use a new namespace for corrections.

Reads exclude the target month, future finalizations and evidence outside the configured history window. The combined snapshot limit is 100,000 observations per group. Split large cohorts before writing. Schedule `pruneBefore(segment, exclusiveMonth)` separately after checking retention needs. The method permanently deletes older months in that segment. Storage encryption, backups, authorization and retention schedules belong to the host.

## Choose a profile

Supply a paired replay for one source over identical visits and the same time window. Count current first-read cache hits, stale first reads and all backend calls for each profile. A fresh value fetched on a miss is neither a fresh hit nor a stale read. Do not substitute the all-read stale counter from the v0.9 experiment. Use [paired replay](replay.md) or host-supplied trials. The host provides the last active profile and online status. The library does not generate counterfactual observations from a single live stream.

- By default require at least 100 visits and a closed evaluation period no older than 35 days.
- Exclude a candidate with less than 50% fresh hits, more than 1% stale openings or over four calls per visit.
- Maximize (fresh hits − 0.08 × calls) / visits. Keep the current eligible profile when the improvement is at most 0.02. Hard limits always take precedence.
- ECONOMY uses the supplied timing policy. COVERAGE adjusts only the admission threshold and refresh penalty. Both keep source limits, expiry and permitted hours. Use matching settings in the paired replay.

These defaults are illustrative. Tune the guard against local service objectives. A refused plan returns DEMAND and no new jobs. Offline sources, stale or missing trials and failed quality gates skip history reads. SQL failure or an unavailable cohort cancels preparation for that source batch. The next invocation can recover. Invalid routing and cancellation propagate. Existing queued work and foreground reads remain under host control. Pausing preparation alone cannot protect a failed backend from foreground traffic.

## Verify behavior and scale

Run `./gradlew :cacheoncue-storage:verifyStorage` with the pinned integration fixtures. Separate JVMs write, observe database downtime, then read the retained snapshot after restart. Tests include replay, conflict rejection, namespace isolation and pruning.

Run `./gradlew :cacheoncue-adaptive:scaleGuarded` to plan 4,000 shards of 1,000 synthetic keys on a 256 MiB heap. The fixture rotates seven sources and eleven fixed offsets. Each shard has an independent allocation of 300 jobs and 160 per hour. All useful jobs in a shard compete for one hour. One source goes offline during shards 1000 through 1999. The run admits 617,120 jobs, skips 3,239,880 on capacity and suppresses 143,000 during the outage.

This measures planner work with an in-memory reader and small histories. It does not test four million simultaneous connections, real query throughput or end-user latency. Divide a source's budget across shards before invoking the planner. Use the scheduler for shared runtime limits.

## Review compatibility

After building all modules, run `python3 scripts/check_jvm_api.py`. The baseline hashes sorted public declarations from javap for top-level JVM classes. It also catches some Kotlin internal declarations exposed in bytecode. Nested classes, Kotlin metadata, behavioral compatibility and source-level named parameters need separate review. Inspect intentional changes before regenerating with `python3 scripts/check_jvm_api.py --snapshot .`. The seven independent consumer examples exercise the Maven artifacts in a separate build.
