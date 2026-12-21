# Private candidate evaluation

Use a full JDK 17 or 21. From a clean checkout run `./gradlew clean test publish`, then `./gradlew -p examples/consumer clean run`. The only Maven destination is build/repository. Use the same version as VERSION for every CacheOnCue dependency. See the [architecture](framework.md), [rollback instructions](../ROLLBACK.md) and [original compatibility baseline](rc1.md). Use synthetic data.

## RC2

Use GuardedPlanner.planWithinTraffic when comparing against a demand-only replay. Supply the same source, period and attempts in all arms. A missing demand baseline disables preparation. The selected profile passes directly into plan construction. The current argument of plan is a prior preference and cannot enforce a traffic ceiling. Multiple batches still require a shared [dispatch budget](traffic.md).

The in-memory store signals backing eviction. Hot-only eviction retains the backing snapshot. Tiered loads retain their generation until completion to notify subscribers that join during a fetch. Each emission checks maximum age, including the initial replay. Observation never polls a store and expiration alone does not fire a timer. Use read for a new freshness check. Custom stores manage their own eviction behavior.

Repeated forecast corrections at a month boundary reuse up to 256 fits within a planning round. Entries never cross rounds. No database migration is needed.

## RC3

For a single source, create one DispatchBudget per cycle. Wrap a cache in BudgetedCache before handing it to the scheduler's cacheExecutor. Pass the profile returned by planWithinTraffic and a callback returning the currently authorized profile. The wrapper rejects obsolete profiles and debits the shared allowance before each preparation. A failed claim returns false, which the scheduler treats as rejection. A failed load keeps its charge. For multiple preparations of one key or cross-process quotas, use separate routing and the distributed scheduler. Demand reads still go through the underlying cache. Inspect metrics() to separate quota denials, failed loads, cancellations and work that expired after admission. Close only once after all users of the underlying cache have drained.

The optional cacheoncue-redis-lettuce artifact implements HotSnapshots. Use a dedicated RedisClient configured for the deployment's authenticated URI, transport requirements, connect timeout, bounded request queue and rejection of disconnected commands. Create LettuceSnapshots(client) once on an IO thread. Register it as the Spring HotSnapshots bean or inject it directly into TieredCache. Close the cache, then the adapter, then the host-owned client. The adapter shares a binary connection and uses the same revision keys and TTL units as RedisSnapshots. Initial connection failure prevents construction. During an established connection's outage the tiered cache can use PostgreSQL. A command timeout does not guarantee that Redis discarded the command.

The integration task `:cacheoncue-redis-lettuce:verifyLettuce` uses the pinned Linux fixture. It reads and writes across both adapters, measures connections during 1,024 operations, stops Redis, then verifies reconnect on the same client. This checks connection reuse under concurrency without claiming a production throughput figure.

Spring refresh and invalidation now suspend. HTTP routes are unchanged. A refresh timeout returns 504. Recompile direct Kotlin callers of CacheManagement and call from a coroutine. Applications using only the original storage module do not acquire a Lettuce dependency.
