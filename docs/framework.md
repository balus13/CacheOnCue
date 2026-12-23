# CacheOnCue v3.0.0-RC13 · Runtime design

Status — private build. Kotlin 2.1.21, JVM 17 bytecode. The [verification guide](candidates.md) defines the API baseline and evaluation limits. The project has no public Maven release.

The [Python SDK](python.md) owns a separate local cache. Python workers can share the same planning and admission authority over HTTP.

See the [blocking read measurements](../study/fast-read.md) for the JVM fast path and its limits.
See [shared reads](../study/shared-reads.md) for concurrent readers, allocation and the 3.0.0-RC13 trade-offs.

## Module boundary

| Artifact | Owns | Depends on |
| --- | --- | --- |
| cacheoncue-api | Generic source, snapshots, storage, cache lifecycle and typed prediction contracts | Coroutines and Kotlin |
| cacheoncue-core | Factory, per-key concurrency, age policy, observation and bounded in-memory tiers | api |
| cacheoncue-java | [Java builder and future-based API](../examples/java/src/main/java/Inventory.java), guarded batches | core, adaptive |
| cacheoncue-engine | [Loopback HTTP and gRPC planning and admission](engine.md) | adaptive, gRPC, Protobuf |
| cacheoncue-prediction | Monthly estimators, event revisions and optional local visit bands | Kotlin |
| cacheoncue-cohorts | Incremental membership, bounded batches and local preparation windows | api, prediction |
| cacheoncue-adaptive | [Feedback, model selection and budget allocation](adaptive.md), [paired replay](replay.md), [automatic selection](automatic.md) and [distributed replay](distributed.md) | cohorts, core at runtime |
| cacheoncue-scheduler | [Local queue, execution limits and restart recovery](scheduler.md) | core |
| cacheoncue-storage | [PostgreSQL revisions and Redis hot copies](storage.md) | core |
| cacheoncue-redis-lettuce | Optional shared Redis connection | storage, Lettuce |
| cacheoncue-cluster | [Distributed queue, leases and source limits](cluster.md) | scheduler |
| cacheoncue-observability | [Counters, histograms and trace propagation](observability.md) | api, adaptive, Micrometer, OpenTelemetry |
| cacheoncue-spring-boot4-starter | [Spring Boot 4 integration](spring.md) | storage, Spring MVC 7, JDBC, Actuator |
| cacheoncue-spring-boot-starter | [Auto-configuration, management and readiness](spring.md) | storage, Spring Boot MVC, JDBC, Actuator |
| cacheoncue-billing | Optional payment history adapters plus the original Kotlin reference sources | api, cohorts |

The generic library does not import account types. The billing adapter uses the same
[forecast implementation](../core/src/Plan.kt) as the original sample. The old namespace
`example.cacheoncue` remains available through the optional billing module. The old shell
build, network integration fixtures and research code retain their existing entry points.
The Gradle tests exercise the new runtime separately.

## Use from another build

Run `./gradlew clean test publish` in the repository. The only configured publication
destination is the local directory `build/repository`. For an independent Gradle project,
point a Maven repository at that directory and include the following dependency.

```kotlin
implementation("io.github.balus13.cacheoncue:cacheoncue-core:3.0.0-RC13")
```

For Java, use `io.github.balus13.cacheoncue:cacheoncue-java:3.0.0-RC13` and import `io.github.balus13.cacheoncue.jdk.CacheOnCue`. The [Java build](../examples/java/build.gradle) uses the application plugin and no Kotlin compiler.

Add `io.github.balus13.cacheoncue:cacheoncue-billing:3.0.0-RC13` for the monthly
payment strategy. The [inventory app](../examples/consumer/build.gradle) restricts the
CacheOnCue group to the local repository so a missing artifact fails the build.

## Read and refresh

Use `CacheOnCue.create<K, V> { source { key -> ... } }` once per owned authorization scope.
Keys must be immutable, with equality including tenant, user, permission scope and schema
where applicable. Enforce access before calling the cache. Close the cache and cancel
collectors on logout. Only use immutable complete values.

| Operation | Behavior |
| --- | --- |
| get / read | Return a value / timestamped snapshot. Ignore future timestamps and copies older than maxAge. Load on miss. |
| refresh | Bypass stored data and join an existing fetch for the key, if any. |
| observe | Collect current local state and subsequent changes as a conflated Flow. A missing or invalidated snapshot gives null. Start a read separately. |
| prepare | Admit a job at or after due and before deadline. Fetch from the source into the requested tier. A concurrent HOT request takes precedence. |
| invalidate | Remove both copies and detach the current fetch. A detached response cannot overwrite the new value. |
| close | Stop accepting calls, cancel owned work and finish observation. Repeated calls are safe. |

The default freshness policy allows a cached response for up to 96 hours. Set
`refreshAfter = Duration.ofMinutes(15)` to enable periodic checks on reads.
An automatic failure preserves the last copy and invokes `onBackgroundFailure`.
The handler must be fast and must not throw. Its retry cooldown uses a bounded history,
so a key evicted from that history may retry earlier. A manual refresh bypasses the cooldown.
Observation is event driven. No timer fires solely because a value ages or is evicted.
Collectors should use the timestamp for display and should re-read on resume.

The runtime owns a supervisor scope. A cancelled waiter does not cancel a shared fetch.
Each instance admits 1,024 distinct pending keys by default. A further unique foreground
request raises CacheBusyException. Background refresh skips a saturated queue. Sixteen
fetches can execute concurrently. The default 30-second coroutine timeout includes waiting
for a permit. Sources must cooperate with cancellation and enforce their own I/O timeouts.
There is no cross-process quota. The cache does not authorize users or revoke values
already delivered to a caller.

## Forecast to execution

[ForecastExecutionTest](../framework/billing/src/test/kotlin/ForecastExecutionTest.kt)
uses three historical payments, then advances a clock to March 3 and March 5.
A March 6 visit reuses the second result. A later payment invalidates it before another read.
The test disables automatic revalidation to count only the scheduled and explicit calls.

The host creates a BillingHistory and calls BillingPlanner.plan with an explicit cutoff.
It owns the pending job list, replaces obsolete plans and submits each job during its
window. Excluded accounts yield an empty list. The in-memory runtime fetches even for HOT. The [storage module](storage.md) can promote a fresh copy.
Calling prepare directly after completion can fetch again. The optional
[scheduler](scheduler.md) retains completed job identities and can restore a local queue.

## Concurrent memory reads on the JVM

Choose striped memory for a shared cache with concurrent reads spread over many keys. Use the default store when you need one global LRU or expect large imbalances across keys. See the [measurements and reproduction steps](../study/striped-reads.md).

For balanced traffic, `StripedMemoryStorage.forReaders<K, V>(4096, 512, 16)` in Kotlin or `.stripedForReaders(4096, 512, 16)` on the Java builder chooses a fixed count at construction. The reader estimate is a sizing hint only. See the [8–32 reader study](../study/reader-scale.md).

Striped replacement reuses the existing node. Empty stripes release their key index. See [allocation measurements](../study/replacement.md).

Kotlin

```kotlin
val cache = CacheOnCue.create<String, String> {
    storage = StripedMemoryStorage(1024, 128, 16)
    source { key -> loadValue(key) }
}
```

Java

```java
var cache = io.github.balus13.cacheoncue.jdk.CacheOnCue.<String, String>builder()
    .stripedCapacity(1024, 128, 16)
    .source(key -> loadValue(key))
    .build();
```

The last choice of `capacity` or `stripedCapacity` wins. Each build owns a fresh store. Close the cache when its owner stops. Use immutable keys with stable, fast, side-effect-free equality and hashing.

- The stripe count must be a positive power of two up to the total capacity. Hot capacity must be zero or between the stripe count and total capacity, inclusive.
- Each tier divides its capacity evenly. Lower stripe indices receive any remainder, one entry each. The example gives 64 backing slots and 8 hot slots per stripe. A 65th key in one stripe can evict its oldest backing entry even if other stripes are empty.
- The striped store uses one key lookup for `tierOf` and leaves both LRU orders unchanged. See [direct lookup costs](../study/direct-tier.md).
- Each stripe maintains its own backing and hot LRU lists. Hits on different stripes can proceed independently with the system UTC clock and background refresh disabled. Repeated reads of the same key instance can reuse the latest entry within its stripe. The default memory store retains its global eviction order.
- Custom clocks and background refresh keep the runtime lock. Loads, refreshes, invalidation and admission limits remain coordinated across all stripes. Expired or missing entries are checked again under the runtime lock before a load starts. No application API changes are required for other SDKs.

## Adaptive eviction on the JVM

To retain frequently reused keys during scans, try [adaptive eviction](../study/adaptive-eviction.md). This mode retains bounded key-only history. Configure it explicitly and compare source calls on your workload.

## Storage and migration

MemoryStorage keeps 1,024 backing entries and 128 hot entries by default. Both are volatile.
Hot eviction leaves the backing copy. Backing eviction removes both. A custom CacheStorage
must be exclusively owned, bounded and nonblocking. Custom storage calls run under the cache lock.
Do not perform database I/O in those callbacks. The PostgreSQL and Redis fault harness
still implements the reference Tiers interface and does not implement the new storage contract.
An asynchronous storage boundary with versioned writes is needed before using network stores.

For an existing billing client, keep the reference path for live operations. First run the
new planner and runtime against isolated synthetic histories. Compare eligibility, job
windows, reads after invalidation and source call counts. Do not share writes or reuse
local queue files across the two implementations. To roll back, stop the new job producer,
close the cache and resume the previous path from a clean local store.

## Evaluation

See the [monthly forecast comparison](prediction.md) for the temporal holdout and streaming checks. The earlier synthetic cache study uses the reference implementation.
