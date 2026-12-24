# CacheOnCue

Predictive snapshot caching for Kotlin, Java, Python, Go, TypeScript and C#.

An account screen may open at the same point in each billing cycle. CacheOnCue uses payment history to propose a visit date, schedules preparation within source limits and checks snapshot freshness before display. A durable copy can survive hot-cache eviction.

**[v3.0.0-RC92](RELEASE.md) · Private build** · Java 17 or 21 · Kotlin 2.1.21 · [Apache 2.0](LICENSE) · [Project lead](AUTHORS.md)

[Upgrade from 2.20.0](docs/migration-v3.md) · [Technical white paper](docs/white-paper.md) · [Private deployment guide](deploy/README.md)

[Private verification results and open checks](docs/verification.md)

[Run a local example in any of the six SDKs](docs/quickstart.md) · [Test the opt-in JVM predictor](docs/quickstart.md#opt-in-jvm-forecast)

[JVM tier and read costs](study/direct-tier.md) · [Concurrent JVM reads with striped storage](study/striped-reads.md) · [Single-key optimization](study/shared-reads.md)

[Choosing prefetches under a source budget](docs/probability-prefetch.md)

[Personal dates and return probabilities](docs/personal-forecast.md)

[Adaptive monthly estimates and prediction intervals](docs/monthly-selection.md)
[Opt-in redistribution of monthly JVM windows](docs/paired-windows.md)
[Shadow evaluation and daily limits](docs/window-shadow.md)
[Risk-aware window comparison](docs/risk-shadow.md)
[Group strategy selection in shadow mode](docs/strategy-shadow.md)
[Incremental updates and group loss limits](docs/incremental-strategy.md)


[First-event calibration and accuracy tradeoffs](docs/monthly-calibration.md)

[Optional monthly window centering and paired results](docs/monthly-window.md)

## Private 3.0 candidate

Kotlin, Java, Python, TypeScript and C# use the candidate version. The Go SDK
remains at 2.29.0 with the same [v2 imports](docs/go.md). Read its version
from [go/VERSION](go/VERSION). The engine still uses the v1 wire contract.

## Version 2 migration

Go consumers must use `github.com/balus13/CacheOnCue/go/v2`. The JVM API and v1 wire schema are preserved. See the [migration and release checklist](docs/v2.md).

## Upgrading from 1.5.0

Background refresh now requires an explicit interval on all six clients. Set 15 minutes on JVM or 900 seconds in Python to retain the old implicit behavior. Read the [shared policy](docs/parity.md) before upgrading.

## Evaluation

[Profile the JVM](study/PROFILING.md) or [replay external transaction histories](validation/README.md). External purchases are proxies for recurring demand. They do not establish production hit rates.

See the [load test and Java comparison](study/README.md) for reproducible synthetic workloads.

## Start here

Choose the [Kotlin example](examples/consumer/src/main/kotlin/Inventory.kt) or the [Java example](examples/java/src/main/java/Inventory.java). Both use the same cache runtime. See the [upgrade and verification guide](docs/candidates.md) for the changes since RC1 and instructions for rebuilding the private artifacts.

## .NET SDK

Use [C# on .NET 10](docs/dotnet.md) for local snapshots and optional HTTP planning. Run `bash scripts/verify_dotnet.sh` to build a local NuGet package and exercise the [ASP.NET Core example](examples/aspnet/Program.cs) over loopback.

## TypeScript SDK

Use the [Node.js 22+ SDK](docs/typescript.md) for local reads and optional HTTP admission. The [NestJS inventory example](examples/nestjs/inventory.ts) demonstrates shared requests, manual refresh and invalidation. Run `bash scripts/verify_typescript.sh` to build and test both.

## Go SDK

The [Go 1.22+ SDK](docs/go.md) provides bounded local snapshots and optional HTTP planning. Run the [inventory example](go/example_test.go) with `(cd go && go test -run ExampleNew)`. Local reads require only the Go standard library.

## Python SDK

The [Python 3.11+ SDK](docs/python.md) supports local asyncio caching and HTTP admission through the optional Prediction Engine. Try the [FastAPI inventory service](examples/python/inventory.py) or the [Jupyter tutorial](examples/python/cacheoncue.ipynb). The base wheel has no third-party runtime dependencies.

## Run the Prediction Engine

The optional [Prediction Engine](docs/engine.md) accepts gRPC and HTTP requests on loopback. It proposes work and checks source capacity before dispatch. The application continues reading and refreshing the cache locally.

```sh
./gradlew :cacheoncue-engine:test :cacheoncue-engine:installDist
python3 integration/engine.py
```

See the [hybrid contract and conformance examples](conformance/README.md) for the JVM and Python reference checks.

## Evaluate the trade-offs

Use the [traffic controls](docs/traffic.md) to limit speculative work across batches. The guide compares the cost of faster first reads and covers the Spring Boot recovery test.

The [readiness study](docs/readiness.md) compares blocking calls, stale responses and total source traffic on four million synthetic keys. A separate JVM test measures recovery from a slow source. See the [recorded results](verification/readiness/report.md) or run `./gradlew readinessReport` for a small sample.

## Connect a Spring Boot service

For new applications use the [Spring Boot 4 starter](docs/spring.md).
Boot 3 support is experimental and requires explicit selection for existing hosts.
Review the [Boot 3 dependency findings](SECURITY.md) before adoption.
Both starters configure PostgreSQL and Redis for a host-supplied snapshot loader. Run the [standalone demo](examples/spring/compose.yml) to check health, protected management operations and fallback after a Redis outage.

## Combine events from multiple instances

Use [distributed replay](docs/distributed.md) to deduplicate a shared event stream, process independent shards and recover completed work. See the [JDBC example](examples/consumer/src/distributed/kotlin/Distributed.kt).

## Automate monthly decisions

The [automatic planner](docs/automatic.md) records foreground demand, checks repeat-read quality and stores the next profile in PostgreSQL. See the [standalone consumer](examples/consumer/src/automatic/kotlin/Automatic.kt) for a full simulated month.

## Compare preparation policies

Use [paired replay](docs/replay.md) to compare two profiles on a closed month and pass the measured costs and opening quality to the source guard. The [consumer example](examples/consumer/src/replay/kotlin/Replay.kt) uses an isolated synthetic trace.

## Protect a source

Use [guarded preparation](docs/guarded.md) to persist closed cohorts, choose a profile from paired trials and pause new jobs when evidence or source health deteriorates. Try the [guarded consumer](examples/consumer/src/guarded/kotlin/Guarded.kt).

## Time a preload

Use the optional [prefetch planner](docs/prefetch.md) to choose a lead time, skip low-value work and share hourly limits across cohorts. The [timing example](examples/consumer/src/timing/kotlin/Timing.kt) shows how to prioritize fresh openings for a source with limited capacity.

## Observe and compare

The [observability guide](docs/observability.md) connects Micrometer, Prometheus,
OpenTelemetry and two Grafana dashboards. Run `./gradlew performanceReport` for a
synthetic comparison of cache policies and a separate concurrency test.

## Coordinate workers

The [cluster module](docs/cluster.md) shares PostgreSQL job leases and source limits
across JVMs. It supports worker recovery and optional revision polling for Redis readers.

## Store snapshots

Use the [PostgreSQL and Redis adapter](docs/storage.md) to persist versioned snapshots,
promote fresh data and recover after hot eviction. By default, hot reads verify the current
revision in PostgreSQL. See the guide for the real-server test and failure semantics.

## Execute a plan

The optional [scheduler](docs/scheduler.md) dispatches jobs within their local windows,
limits concurrent work per source and resumes pending jobs from a local checkpoint.
Try the [restart example](examples/consumer/src/schedule/kotlin/Schedule.kt).

## Adapt the next cycle

The optional [adaptive planner](docs/adaptive.md) scores forecasts against actual visits,
adjusts preparation dates and allocates a limited number of calls across cohorts.
See the [standalone example](examples/consumer/src/adaptive/kotlin/Adaptive.kt).

## Forecast and group visits

The [monthly planning guide](docs/prediction.md) covers three estimators, optional
visit-hour bands, incremental membership and streaming cohorts. See the
[standalone forecast example](examples/consumer/src/forecast/kotlin/Forecast.kt).

## Try the Kotlin and Java APIs

This build is private. Use a full JDK (17 or 21). The wrapper downloads Gradle 8.12.1.
The first command runs the module tests and writes artifacts to `build/repository` inside this checkout.
The second builds eleven examples covering inventory, forecasts, adaptive planning, scheduled execution, telemetry, timing, source protection, paired replay, automatic selection, distributed routing and shared dispatch quotas. The third runs the Java consumer and conformance suite.

```bash
./gradlew clean test publish
./gradlew -p examples/consumer clean run forecast adaptive schedule telemetry timing guarded replay automatic distributed budget
./gradlew -p examples/java clean run conformance
```

```kotlin
suspend fun stock(sku: String, lookup: suspend (String) -> Int): Int {
    return CacheOnCue.create<String, Int> {
        source { lookup(it) }
    }.use { cache ->
        val available = cache.get(sku)
        check(cache.get(sku) == available)
        available
    }
}
```

Import `io.github.balus13.cacheoncue.CacheOnCue`. In an application, reuse the instance across reads in one authorization scope. Close it at the end of that scope.
See the [working consumer](examples/consumer/src/main/kotlin/Inventory.kt), [runtime design](docs/framework.md) and [billing walkthrough](framework/billing/src/test/kotlin/ForecastExecutionTest.kt).

The following experiments and shell commands use the retained reference implementation. Running `bash build.sh` recreates the root build directory, so run the Gradle publication task again afterwards.

## Check the evidence

[Reproduce the results](docs/reproduction.md) or run `python3 scripts/check_study.py` from the repository root to check all 450 saved study rows without installing dependencies. The adaptive study scores cache reads by tier. The timing pilot below counts simulated responses under one second.

## Run a forecast

Start in the repository root on Linux x86-64 as a regular user. Install Java, Python 3, Bash, curl, diff and GNU coreutils. The first command downloads pinned build dependencies from Maven Central. The second compiles the modules and runs local tests. The example uses synthetic data and needs no database.

```bash
bash build.sh setup
bash build.sh
bash examples/run.sh
```

Three payments on the 5th, 6th and 7th lead to this [example](examples/PlanVisit.kt) in UTC.

```text
Expected visit: 2027-03-06
2027-03-03T01:00:00Z  prepare durable copy
2027-03-05T01:00:00Z  refresh and promote
```

The example prints a schedule. Your worker executes the jobs. To trace a cold read, a hot hit and a durable read after reopening the store, run the bundled sample after building.

```bash
java -cp 'build/*:.tools/kotlin-stdlib-2.1.21.jar' example.cacheoncue.sample.MainKt
```

## Choose a read policy

| Situation | Starting point | What to verify |
|---|---|---|
| Unreliable change notifications | STRICT with default trust settings | Direct reads can increase waiting time |
| One preparation window | SINGLE | A failed request can leave no usable copy |
| Spare capacity before an outage | Compare one fetch with P3R1 | Count extra requests and version mismatches |
| Stable, observed histories | EMPIRICAL | Recheck error rates when behavior changes |

The prototype uses small batches of equal-cost units. A historical risk filter can fail under drift. The schedule does not reserve capacity across independent callers. Use synthetic inputs while evaluating it.

## When is a second request useful?

In the [synthetic timing pilot](simulation/results/timing_summary.csv), each policy saw 6,580 visits per scenario. The table counts correct displays under one simulated second, wrong versions and total attempts. Real application latency and traffic depend on the deployment.

| Demand | Preparation | Fast and correct | Wrong | Attempts |
|---|---|---:|---:|---:|
| Regular | D−2 | 4,488 | 299 | 12,180 |
| Regular | D−1 | 4,588 | 258 | 12,180 |
| Regular | D−3 and D−1 | 5,073 | 286 | 17,780 |
| Frequent changes | D−2 | 1,880 | 1,857 | 12,180 |
| Frequent changes | D−3 and D−1 | 1,880 | 2,206 | 17,780 |

With regular demand the second request added 485 fast correct displays relative to D−1 and cost 5,600 extra attempts. Under frequent changes it added no fast correct displays over D−2 and increased wrong versions by 349. Test freshness and traffic together before enabling an extra window.

## Verify the adapters

Install unzip, tar and xz. The integration suite launches short-lived PostgreSQL and Redis processes on loopback. Use a disposable, unprivileged Linux environment.

```bash
bash integration/run.sh setup
bash verify-candidate.sh
bash examples/run.sh
python3 scripts/check_release.py
```

## Explore the project

- [Project page](site/index.html) · [Architecture and integration boundaries](docs/architecture.md)
- [Adaptive planner and experiment](docs/P6.md)
- [Two-process storage test](integration/README.md)
- [Simulation guide](simulation/README.md)
- [Release notes](RELEASE.md) · [Rollback](ROLLBACK.md) · [Security](SECURITY.md)
- [Dependencies](THIRD_PARTY.md) · [Contributing](CONTRIBUTING.md) · [Citation](CITATION.cff)

The previous working name was DemandCache. Replace imports under `example.demandcache` with `example.cacheoncue` and rebuild clients. This version is distributed as source only. No Maven coordinates are published.

## Java

Build the local artifacts with `./gradlew publish` and run `./gradlew -p examples/java clean run`. The [Java example](examples/java/src/main/java/Inventory.java) depends only on cacheoncue-java and its transitive runtime dependencies.

```java
import io.github.balus13.cacheoncue.jdk.CacheOnCue;

// Inside a method
try (var cache = CacheOnCue.<String, Integer>builder().source(String::length).build()) {
    int size = cache.getAsync("inventory").join();
}
```
