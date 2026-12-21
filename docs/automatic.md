# Automatic profile selection

The optional v0.12 controller evaluates one closed calendar month at a time and applies the winning profile to the following month. The [standalone consumer](../examples/consumer/src/automatic/kotlin/Automatic.kt) uses a simulated clock and an in-memory profile store. Use PostgreSQL to preserve decisions across restarts.

For multiple writers or recovery of raw events after a restart, use [distributed replay](distributed.md).

## Connect a source

Use one coordinator and one complete event stream per namespace, source and zone. Allocate separate namespaces for independent shards, tenants and model configurations. Divide capacity across shards before planning. Keep opaque keys immutable.

```kotlin
val profiles = PostgresProfiles(pool, "inventory-v1")
profiles.initialize()
val journal = AccessJournal<Long>("inventory", zone, clock, limit = 100_000)
val tracked = journal.observe(cache)
val controller = AutomaticPlanner(
    journal, profiles, guard,
    partition = { key -> sourceFor(key) },
    forecasts = { month -> frozenRequests(month) },
    complete = { month -> verifiedFeed(month) },
    push = true,
    observer = DecisionMetrics(registry, "inventory"),
    online = { sourceAvailable() }
)
val job = controller.start(scope, Duration.ofHours(1)) { error -> recordFailure(error) }
```

- Call initialize once during migration with DDL privileges. Use a bounded JDBC pool with timeouts and auto-commit. Use the observability module for DecisionMetrics or omit the observer.
- Route foreground get and read through the wrapper. Each attempt is captured before delegation, including a request whose backend later fails. Refresh, preparation, observation and eviction do not count as visits. The wrapper delegates close to the underlying cache.
- Call `journal.changed(key)` once per authoritative version change, including changes that do not invalidate the live cache. For reliable push, separately invalidate the runtime cache. The push flag only controls the replay. Never infer a change from eviction.
- Supply immutable [pre-cycle requests](replay.md), including accounts without a visit. Verify complete change coverage before returning true. A false answer closes the cycle as incomplete. Throw a transient exception instead if a dependency needs a retry. Replay needs finalized pre-cycle evidence for each cohort.
- Use `controller.jobs(requests)` for each current, jointly budgeted batch. Submit returned jobs to the [scheduler](scheduler.md). The host owns duplicate suppression, retries, already queued jobs and live read protection. Cancel and join the polling job at shutdown.

## Decision boundaries

Polling runs immediately and then waits the configured delay after each run. Each pass evaluates only the most recently closed local month. It does not backfill older months. A persisted decision for that cycle avoids repeat work. The controller retries exceptions after reporting them to the supplied handler. A throwing handler terminates polling. Cancellation propagates.

First apply the [source guard](guarded.md). Independently exclude each profile whose stale repeat reads divided by all repeat reads exceed repeatStaleCeiling, which defaults to the guard's stale ceiling. Zero repeat reads supply no extra veto. Reapply the same eligibility, cost and switching rules to the remaining candidates. An unsafe active profile loses its switching preference. If neither candidate qualifies, DEMAND suppresses new preparations. A subsequent complete cycle may enable them again. This is monthly selection using simulated cache outcomes. It cannot immediately detect or reverse live latency spikes.

Only the latest source decision is persisted. A single PostgreSQL upsert accepts a newer cycle and rejects equal or older cycles. A losing evaluator reloads the winner. Changing settings or replacing a bad feed does not overwrite a finalized cycle. Rotate the namespace for a deliberately separate evaluation. A profile expires at the earlier of the next month boundary or the guard age limit. Missing current history, an offline source or a failed SQL read yields no new jobs.

## Operational limits

The synchronized journal holds up to two months of timestamps, event kinds and opaque keys in memory. The event limit applies per month. A partial first month, overflow, an unverified change stream or a key outside the frozen forecast set prevents promotion. A process restart loses the uncommitted trace. The saved decision survives, but future promotion requires another complete month. Do not combine independent partial journals by letting their writers race. The database prevents duplicate commits and cannot merge their evidence.

Import [decisions.json](../observability/grafana/decisions.json) with a Prometheus data source. Panels show committed decisions, transitions, fresh openings, stale openings, stale repeat reads and simulated source calls per opening. Ratios use aggregate counters since process start and omit zero denominators. Counters reset on restart. Only winning commits emit metrics. An observer failure does not undo the stored choice. Never use customer identifiers as cache labels.
