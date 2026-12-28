# Build verification and upgrade history

Use a full JDK 17 or 21. From a clean checkout run `./gradlew clean test publish`, then `./gradlew -p examples/consumer clean run`. The only Maven destination is build/repository. Use the same version as VERSION for every CacheOnCue dependency. See the [architecture](framework.md), [rollback instructions](../ROLLBACK.md) and [original compatibility baseline](rc1.md). Use synthetic data.

## SDK contracts for 3.0.0

Use `VERSION` for the JVM, Python, TypeScript and .NET SDKs. The Go module
continues on `github.com/balus13/CacheOnCue/go/v2` with its own version.
The [migration trial](migration-v3.md) lists the known cross-major changes.

| Boundary | Contract check |
|---|---|
| Kotlin and Java | Compare the 14 modules on the JVM 17 target, including nested public declarations. Rebuild consumers on JDK 17 and 21. Java 25 runs a separate consumer built on JDK 21. |
| Spring | Use the Boot 4 starter only. The former Boot 3 starter is outside this release. |
| Python | Install the SDK and example dependencies on CPython 3.11 through 3.14. Run Jupyter separately in Verify. |
| Node | Check ESM imports, TypeScript declarations, cache tests and NestJS on Node 22 and 24. |
| .NET | Build the library for net10.0. Restore that package into both the .NET 10 and .NET 11 test consumers. |
| Go | Retain the v2 module path. Run the race detector and the offline external consumer. |

The [SDK compatibility matrix](https://github.com/balus13/CacheOnCue/actions/runs/52224194000)
covers the additional platforms at `6ed76e8`. It does not exercise every
combination of operating system, framework and runtime.

Before changing a contract, compare the proposed checkout with the previous
build using `scripts/compare_jvm.py` and rerun the conformance traces. Review
the diff before updating any baseline. The JVM fingerprints include compiler
output and can change when the toolchain changes. They do not prove semantic
equivalence. Keep implementation fingerprints in `verification/sdk-v2.json`
and document changes to wire fields, defaults and failure behavior.

## RC2

Use GuardedPlanner.planWithinTraffic when comparing against a demand-only replay. Supply the same source, period and attempts in all arms. A missing demand baseline disables preparation. The selected profile passes directly into plan construction. The current argument of plan is a prior preference and cannot enforce a traffic ceiling. Multiple batches still require a shared [dispatch budget](traffic.md).

The in-memory store signals backing eviction. Hot-only eviction retains the backing snapshot. Tiered loads retain their generation until completion to notify subscribers that join during a fetch. Each emission checks maximum age, including the initial replay. Observation never polls a store and expiration alone does not fire a timer. Use read for a new freshness check. Custom stores manage their own eviction behavior.

Repeated forecast corrections at a month boundary reuse up to 256 fits within a planning round. Entries never cross rounds. No database migration is needed.

## RC3

For a single source, create one DispatchBudget per cycle. Wrap a cache in BudgetedCache before handing it to the scheduler's cacheExecutor. Pass the profile returned by planWithinTraffic and a callback returning the currently authorized profile. The wrapper rejects obsolete profiles and debits the shared allowance before each preparation. A failed claim returns false, which the scheduler treats as rejection. A failed load keeps its charge. For multiple preparations of one key or cross-process quotas, use separate routing and the distributed scheduler. Demand reads still go through the underlying cache. Inspect metrics() to separate quota denials, failed loads, cancellations and work that expired after admission. Close only once after all users of the underlying cache have drained.

The optional cacheoncue-redis-lettuce artifact implements HotSnapshots. Use a dedicated RedisClient configured for the deployment's authenticated URI, transport requirements, connect timeout, bounded request queue and rejection of disconnected commands. Create LettuceSnapshots(client) once on an IO thread. Register it as the Spring HotSnapshots bean or inject it directly into TieredCache. Close the cache, then the adapter, then the host-owned client. The adapter shares a binary connection and uses the same revision keys and TTL units as RedisSnapshots. Initial connection failure prevents construction. During an established connection's outage the tiered cache can use PostgreSQL. A command timeout does not guarantee that Redis discarded the command.

The integration task `:cacheoncue-redis-lettuce:verifyLettuce` uses the pinned Linux fixture. It reads and writes across both adapters, measures connections during 1,024 operations, stops Redis, then verifies reconnect on the same client. This checks connection reuse under concurrency without claiming a production throughput figure.

Spring refresh and invalidation now suspend. HTTP routes are unchanged. A refresh timeout returns 504. Recompile direct Kotlin callers of CacheManagement and call from a coroutine. Applications using only the original storage module do not acquire a Lettuce dependency.

## RC4

The [budget consumer](../examples/consumer/src/budget/kotlin/Budget.kt) uses the same clock and source allowance for two batches. Run `./gradlew -p examples/consumer budget` after building local artifacts. For a standalone application include cacheoncue-adaptive and your chosen runtime (cacheoncue-core or cacheoncue-storage).

```kotlin
val plan = cacheOnCue(cache) {
    clock = time
    prediction(reader, SourceGuard(TimingPolicy(100))) { "west" }
    traffic(budget, extraBasisPoints = 500) { authorizedProfile() }
}
val work = plan.plan(requests, trial, demandCalls)
```

Planning is blocking and belongs on a host IO thread. Inspect work.batch.selection and submit work.batch.jobs to a scheduler. At dispatch call work.prepare(job) to enforce the shared allowance. The host owns the cache, shared budget, clock, workload partition and authorization callback. Return DEMAND from the callback to stop dispatch, including when the source is offline. A changed profile requires re-planning. The absolute budget limits preparations. The relative comparison uses historical traffic and cannot cap future demand.

For display, call snapshot.stateAt(now, refreshAfter, maxAge). A missing, future or expired snapshot maps to Empty. From refreshAfter through maxAge the result is Stale with a verification timestamp. Earlier results are Fresh by age only. The caller controls its own loading indicator, schedules further clock checks and decides whether stale values may be displayed. Never infer source accuracy from age alone.

### Operational boundaries

- The single-process scheduler still commits a full checkpoint atomically per wave. This preserves recovery compatibility. Frequent updates on large queues can be expensive. Use the PostgreSQL queue for high churn and multiple workers. Changing to an incremental local journal would require a separate crash recovery and migration design.
- The storage adapter keeps observation and generation tracking in LocalSubscriptions. Cluster policy types and distributed replay counter encoding have their own files. Storage schemas and the order of persisted counters are unchanged.
- Run `./gradlew -p quality spotlessCheck detekt` with JDK 21 for [Java and Kotlin formatting](formatting.md). Spotless includes examples and tests. Detekt checks the Kotlin runtime subset.
- After the first build and consumer run, use `python3 scripts/package_source.py` then `python3 scripts/verify_candidate.py` in a clean checkout. The independent build compares 14 sets of four artifacts and the source ZIP. Use a full JDK and retain the Gradle dependency cache.
- For workload assumptions and restrictions see the [readiness study](readiness.md) and [traffic measurements](traffic.md). These are repeatable synthetic scenarios. They establish no deployment history or service-level commitment.

## RC5 Java API

The optional cacheoncue-java module uses the same JVM core and planner. See [Inventory](../examples/java/src/main/java/Inventory.java). Use source for interruptible blocking I/O or asyncSource for a new CompletionStage per load. Return immutable, non-null values and set transport timeouts. Use get for a value, read for a timestamped snapshot and refresh to request a reload. Use the Async variants on event loops. Cancelling one read future detaches that waiter from a shared core load. Failures propagate through the future. Observe callbacks run on IO workers and may receive null after invalidation. Cancel the observation future to unsubscribe.

The builder is single-threaded. Each build owns a new memory store. For an existing tiered runtime, CacheOnCue.wrap transfers close responsibility to the Java handle. Use try-with-resources. Closing cancels pending bridge futures and closes the underlying runtime.

Use plan on a worker thread with one clock and shared DispatchBudget per source and cycle. Supply an active profile checked again at dispatch. Submit only through the returned JavaBatch.prepareAsync for guarded work. Direct cache.prepareAsync checks the time window but bypasses the planner budget. The host owns scheduling, retries and cross-process coordination.

## RC6 Hybrid interoperability

The [versioned contract](../conformance/README.md) defines 30 cases for forecast windows, admission and local reads. The Kotlin and Java paths share one JVM implementation. Python runs an independent reference calculation. Future transport and distributed allocation requirements are documented separately from the executable guarantees.

## v1.1.0 Prediction Engine

The optional [engine](engine.md) uses both HTTP and gRPC on the same host. Existing local applications do not require the engine. Build the protocol and run the installed replay with a full JDK and Python.
