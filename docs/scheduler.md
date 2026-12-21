# Scheduler and execution engine · v0.16.0-SNAPSHOT

Use this optional Kotlin/JVM module to execute a bounded set of planned preparations in
one application. It accepts the same Preparation windows as the [adaptive planner](adaptive.md)
and the [monthly planner](prediction.md). The scheduler can run independently of both.

For multi-process execution, use the separate [cluster queue](cluster.md).

## Run the example

Use the [local Maven setup](framework.md) and add
`io.github.balus13.cacheoncue:cacheoncue-scheduler:0.16.0-SNAPSHOT`.
The [example](../examples/consumer/src/schedule/kotlin/Schedule.kt) also needs the adaptive
artifact. It plans two tiers, advances a simulated clock, reopens the queue, resubmits
the same plan and checks that two windows result in exactly two source calls.

```bash
./gradlew clean test publish
./gradlew -p examples/consumer schedule
```

## Connect a worker

1. Map each real backend to one stable source name. Use the same name across its cohorts.
   Configure SourcePolicy per source. Parallelism defaults to four preparations per wave.
   The planner limits planned calls. Retries consume additional capacity. Apply any
   hard rate limit to all traffic, including foreground reads, at the backend adapter.
2. Convert each allocation job into Work(source, job). Use opaque string tokens that
   resolve to the correct tenant, account, permissions and schema. Recheck authorization
   in cacheExecutor's route callback. Returning null rejects that job.
3. Call enqueue with a finite batch. A batch that exceeds capacity or references an
   unknown source is rejected as a whole. Capacity defaults to 10,000 retained jobs.
   Source, token, tier, due time and deadline together identify one job. If a new forecast
   changes a window, cancel the previous work explicitly. Cancellation returns false
   for running and terminal jobs. An exact duplicate keeps its original state.
4. Start run in a caller-owned coroutine on Dispatchers.IO. Each source polls after
   its previous wave completes, with a default one-second delay. Alternatively call
   tick for one wave per source. Overlapping ticks skip busy sources. Use suspending
   I/O and configure a timeout in the cache or custom Executor.
5. Export metrics periodically and call prune after retaining the history you need.
   It removes only terminal jobs at or past their deadlines. Cancel and join the worker
   before closing the scheduler. Close each cache separately.

```kotlin
suspend fun serve(queue: Scheduler, batch: List<Work>) = withContext(Dispatchers.IO) {
    queue.use {
        it.enqueue(batch)
        it.run(Duration.ofSeconds(1))
    }
}
```

## Dispatch rules

The planner resolves local dates and zone rules before enqueueing. Both scheduler and
cache should share a clock. Admission includes the due instant and excludes the deadline.
An admitted fetch may finish later. The earliest eligible retry time wins, then the
earliest deadline, then insertion order. Within one wave the slowest job determines when
the source can advance. Other sources have independent loops.

| Outcome | Effect |
| --- | --- |
| SUCCESS | Retain a completion record. |
| RETRY | Double the delay from 5 seconds up to 5 minutes. Default maximum is four attempts including the first. |
| OVERLOADED | Also pause the entire source for one minute by default, even when this job has exhausted its attempts. |
| REJECTED | Record failure and stop. |

A retry due at or after the deadline expires. Expired work never gets an extra attempt.
The cache adapter maps CacheBusyException to overload and cache fetch timeouts to retry.
Supply a classifier for known transient exceptions. Unknown exceptions fail closed.
Parent cancellation propagates. Cache loads can outlive a cancelled waiter and be shared
with foreground requests. Per-source limits cover active scheduler dispatches only.

## Recovery and monitoring

Without a directory the queue lives in memory. Supply a dedicated private local directory
to persist it. One open scheduler holds an exclusive file lock. Each change writes a full
versioned snapshot, flushes the file and replaces queue.bin with an atomic move. The
filesystem must support file locking and atomic replacement. A bad checksum, unsupported
format, missing source configuration or insufficient capacity stops recovery. Preserve
the original directory for diagnosis. Only a missing checkpoint starts a new queue.

An entire source wave is acknowledged together. After process exit or cancellation,
unacknowledged jobs may execute again if still eligible. Use idempotent reads. A retry
limit counts committed attempts only. The [process test](../framework/scheduler/src/test/kotlin/RestartTest.kt)
deliberately stops a child JVM between a side effect and acknowledgment. No guarantee
covers power loss, multi-host coordination or exactly-once effects.

The file contains identifiers, windows, attempts and outcomes in plaintext. Avoid personal
data and secrets. The checksum detects accidental corruption. Restrict filesystem access.
Cache values and adaptive feedback require their own stores. Snapshot rewrites and scans
make this implementation suitable for bounded evaluation queues. Benchmark separately
before considering high-throughput use.

Metrics report waiting, running and terminal counts plus attempts and actual retries for
retained entries. These values can decrease after pruning. Duplicates and overloads
accumulate for the queue lifetime. Use pausedUntil(source) for individual pauses and
entry(work) for a job's committed state. A running entry stays WAITING until acknowledged.
