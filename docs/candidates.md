# Private candidate evaluation

Use a full JDK 17 or 21. From a clean checkout run `./gradlew clean test publish`, then `./gradlew -p examples/consumer clean run`. The only Maven destination is build/repository. Use the same version as VERSION for every CacheOnCue dependency. See the [architecture](framework.md), [rollback instructions](../ROLLBACK.md) and [original compatibility baseline](rc1.md). Use synthetic data.

## RC2

Use GuardedPlanner.planWithinTraffic when comparing against a demand-only replay. Supply the same source, period and attempts in all arms. A missing demand baseline disables preparation. The selected profile passes directly into plan construction. The current argument of plan is a prior preference and cannot enforce a traffic ceiling. Multiple batches still require a shared [dispatch budget](traffic.md).

The in-memory store signals backing eviction. Hot-only eviction retains the backing snapshot. Tiered loads retain their generation until completion to notify subscribers that join during a fetch. Each emission checks maximum age, including the initial replay. Observation never polls a store and expiration alone does not fire a timer. Use read for a new freshness check. Custom stores manage their own eviction behavior.

Repeated forecast corrections at a month boundary reuse up to 256 fits within a planning round. Entries never cross rounds. No database migration is needed.
