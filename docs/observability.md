# Observability and performance · v0.13.0-SNAPSHOT

See [automatic selection](automatic.md) for the decision counters and repeat-read quality panels.

## Run the example

Use JDK 17 or 21 and Python 3. From the checkout run

```bash
./gradlew clean test publish
./gradlew -p examples/consumer telemetry
./gradlew performanceReport
```

The publication target is the checkout's build/repository directory. The [example](../examples/consumer/src/telemetry/kotlin/Telemetry.kt)
starts an ephemeral loopback HTTP server, scrapes it and exits. Use
`./gradlew -p examples/consumer telemetry -PmetricsPort=9464` to generate synthetic
traffic for about five minutes. Configure a local Prometheus instance to scrape
`127.0.0.1:9464/metrics` every five seconds. Use a compatible scrape timeout.

Import [decisions.json](../observability/grafana/decisions.json), [runtime.json](../observability/grafana/runtime.json) and
[forecast.json](../observability/grafana/forecast.json) into Grafana and select
your Prometheus data source. Scope the data source to the deployment being studied.
The panels aggregate across instances by cache name. An empty denominator is undefined.
Use a rate interval spanning several scrapes. For infrequent monthly forecasts, select a
longer interval or query increases over a whole evaluation cycle.

## Connect an application

Add `io.github.balus13.cacheoncue:cacheoncue-observability:0.13.0-SNAPSHOT` alongside
the runtime. The application supplies the registry and OpenTelemetry provider. A
PrometheusMeterRegistry comes from micrometer-registry-prometheus 1.14.5.

```kotlin
val metrics = CacheTelemetry("inventory", registry, openTelemetry)
val cache = metrics.cache(
    CacheOnCue.create<String, Int> {
        source(metrics.source(CacheDataSource { key -> lookup(key) }))
    }
)
```

Wrap both the cache and its source exactly once. The storage module supports the same
wrappers around TieredCache and its source. Keep the registry and tracer provider alive
until all work stops. Use one short, stable name per logical cache. Never use account
IDs, tokens or request parameters as labels. HTTP exposure, authentication, sampling,
export destinations and retention belong to the host.

| Prometheus metric | Meaning |
| --- | --- |
| cacheoncue_calls_total | Attempts by operation, including failed calls. Source counts actual invocations, including background and prepared work. |
| cacheoncue_lookups_total | Eligible cache lookups marked hit or miss by the runtime. Coalesced misses may share one load. |
| cacheoncue_duration_seconds_bucket | Histogram by operation and result. The runtime dashboard estimates P50, P95, P99 and P99.9 for successful reads. |
| cacheoncue_predictions_total | Finalized forecasts by exact, near (one day), outside or absent. |

Call `metrics.prediction(expectedDate, actualDate)` once per finalized forecast using
calendar dates in the same zone. Null means a confirmed absence. Leave unknown outcomes
unrecorded. The ±1 day ratio divides exact plus near by all observed visits. The hit
ratio is hits divided by hits plus misses. Source reduction is one minus source calls
divided by read attempts. It can be negative. It assumes one uncached call per read.
A cache hit alone does not establish freshness.

Read, refresh, prepare and source calls produce spans. The default provider is a no-op.
The initiating trace follows the detached load across coroutine dispatchers, including
background refresh. Shared loads have one initiating parent. The host extracts incoming
headers and injects outgoing W3C trace context through its HTTP instrumentation. See
[TelemetryTest](../framework/observability/src/test/kotlin/TelemetryTest.kt) for a
remote-parent test. Invalidate and observation subscriptions are outside these timers.
The module records status without copying exception messages, keys or values.

## Reproduce the comparison

The [benchmark](../framework/observability/src/test/kotlin/Benchmark.kt) uses seed
20261220. Override it with `./gradlew performanceReport -PbenchmarkSeed=123`.
Read build/performance/report.md, comparison.csv, latency.csv and the per-run
Prometheus snapshots. CI compares the fixed-seed counts with the
[committed reference](../verification/comparison.csv) and includes the report
in each job summary. Timings vary with hardware and scheduling.

Each scenario covers 420 accounts, seven sources and six months. The same events,
version changes, 512-entry backing capacity and 128-entry hot capacity apply to all
policies. A visit generates four reads at opening, five minutes, two hours and 25 hours.
About one in ten account-months has no visit. All accounts change at the start of a
month. Every fourth account changes 30 minutes before a visit and every fifth changes
15 minutes after opening. In the drift scenario visits shift three days later halfway
through the replay. This is a deliberately synthetic workload.

| Policy | Rules |
| --- | --- |
| Cache-Aside | Invalidate on every change, load on demand, 365-day age limit. |
| TTL | 24-hour maximum age, no notifications or background work. |
| SWR | Refresh after 24 hours and reject after 96 hours. |
| CacheOnCue | Same age rules as SWR plus scheduled preparation. |
| CacheOnCue Push | Same predictive plan with immediate invalidations on every change. |

The adaptive planner sees the previous three payment dates. Each source gets a
60-call preparation budget per month. The plan freezes before the month's observations.
Jobs run at their due instants using the in-memory runtime. The replay uses a logical
clock, sequential requests and an immediate synthetic source. Background work can
finish before the next event. All source calls count, including preparations for absent
visitors. A stale read has a different version from the simulated source. Fresh first
hits require both residency and the current version at opening.

## Read the results

For stable demand, 1,617 of 2,276 first reads were fresh hits under both predictive
policies. Without notifications, 541 additional openings were stale hits. With push,
no stale reads occurred, but 6,538 source calls were required against 2,733 for
Cache-Aside with the same notifications. After the shift only 1,136 first reads were
fresh hits. These policies trade earlier availability against extra backend work.

A separate wall-clock test warms 1,024 of 2,048 keys, then measures 12,000 reads
with eight workers and another 12,000 with 32. The source suspends for 3 ms.
The test includes Micrometer instrumentation, uses the no-op tracer and excludes
the warm-up. It reports nearest-rank percentiles in nanoseconds and milliseconds.
This run measures the local in-memory runtime. It cannot establish production latency,
Redis performance, network capacity or historical adoption.
