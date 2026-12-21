# Evaluate two preparation policies on a closed trace

Use `PairedReplay` in `cacheoncue-adaptive` to produce a [guarded planner](guarded.md) trial from historical events. The [standalone consumer](../examples/consumer/src/replay/kotlin/Replay.kt) shows a synthetic cohort whose demand increases. The adaptive artifact now brings in `cacheoncue-core` at runtime. No new service is required.

## Workflow

1. Select one isolated source, local time zone, closed calendar month and budget. Pass opaque stable keys for all eligible accounts, including those with no visit. Use the unadjusted forecasts and cohort membership known at local month start. Include a shared history per cohort finalized by that instant.
2. Supply a complete trace of changes and reads. Each CHANGE advances an in-memory version. Set push to true only for immediate reliable invalidation. With push disabled the simulation still needs the change log to evaluate correctness. Mark the first read per key OPEN and subsequent reads READ. Supply every source change even for accounts without visits.
3. Run the suspend function on a worker dispatcher. Give both profiles the same base timing policy and capacity. A separate in-memory CacheOnCue instance per profile starts empty. Both plans are derived before processing the month's outcomes. The same policy transformation is used during guarded planning.
4. Inspect the returned costs. Pass the trial to the guard for the next cycle. A trial closes at the end of the evaluated month regardless of the replay date. No openings yields a null trial and preserves preparation counts. Stale evidence cannot refresh its age through replay.

```kotlin
val evaluator = PairedReplay<Long>({ key -> sourceFor(key) }, capacity = 4096, hotCapacity = 512)
val report = evaluator.evaluate(requests, events, guard.policy, cutoff, push = true)
val selection = guard.choose(cutoff, report.trial, previousProfile)
```

## Semantics and limits

Events may arrive unsorted. Equal timestamps use changes, preparations, openings, then repeat reads. Request order breaks ties within a kind. The simulator rejects unknown keys, duplicate openings, reads preceding an opening, incomplete months, mixed routes or zones and missing pre-cycle history. The caller must establish completeness and correct timestamps. An omitted change cannot be detected from reads alone.

Fresh openings count current cache hits. A miss served by the source is excluded from fresh hits. Stale openings count outdated first reads only. Stale reads include repeats. Each simulated source call is included once in the sum of foreground misses, preparations and background refreshes. Work after the final visit still counts. The guard uses total source calls per opening.

This is a cold-start, zero-latency simulation with bounded memory storage. It never connects to billing systems. It cannot measure live response times, concurrent loads, queue delays, network failures or the effect of an existing warm cache. It holds the trace and plans in memory. Keep batches bounded and partition budgets explicitly. Compare profiles using the same trace and capacity, then validate the chosen policy on a later, unseen month.

Run `./gradlew :cacheoncue-adaptive:test publish` followed by `./gradlew -p examples/consumer replay` to run the tests and the independent consumer against the local Maven repository.
