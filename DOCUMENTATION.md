# CacheOnCue documentation

[Overview](README.md) · [First read](README.md#quick-start) · [Forecast](docs/quickstart.md#opt-in-jvm-forecast) · [Snapshot study](docs/snapshot-study.md) · [Deployment](deploy/README.md)

## Start here

- [Read the 3.0.1 release notes](RELEASE.md) and [historical verification results](docs/verification.md#rc92-readiness)
- [Understand the 12-million-account simulation](docs/snapshot-study.md)
- [Compare one, three and seven sources on a screen](study/invoice/screens.md)
- [Check source formatting](docs/formatting.md)

## Install and upgrade

- [Install from Maven Central, PyPI, npm or NuGet](docs/quickstart.md#install-from-a-registry)
- [Run one SDK from source](docs/quickstart.md#run-one-sdk-from-source)
- [Build and verify the local SDK preview](docs/sdk-preview.md)
- [Review registry access and signing](docs/registry-setup.md)
- [JVM runtime design](docs/framework.md)
- [CacheOnCue for Python](docs/python.md)
- [CacheOnCue for Go 2.29.0](docs/go.md)
- [CacheOnCue for TypeScript](docs/typescript.md)
- [CacheOnCue for .NET](docs/dotnet.md)
- [Cross-language cache policy](docs/parity.md)
- [Spring Boot integration](docs/spring.md)
- [Prediction Engine](docs/engine.md)
- [Upgrade from 2.20.0 to 3.0.1](docs/migration-v3.md)
- [Migration from v1 to v2](docs/v2.md)
- [Upgrade history](docs/candidates.md)

## Plan visits

- [Equal-budget calendar replay](study/invoice/README.md)
- [Sizing a local trial](docs/rc92-sizing.md)
- [Monthly demand and cohort planning](docs/prediction.md)
- [Personal monthly forecasts](docs/personal-forecast.md)
- [Monthly model selection](docs/monthly-selection.md)
- [Monthly forecast windows](docs/monthly-window.md)
- [Calibrating the first event of a month](docs/monthly-calibration.md)
- [Paired monthly windows on the JVM](docs/paired-windows.md)
- [Choosing when to prepare a snapshot](docs/prefetch.md)
- [Probability-based monthly prefetch](docs/probability-prefetch.md)

## Limit work and measure risk

- [Control source traffic](docs/traffic.md)
- [Guarded preparation](docs/guarded.md)
- [Adaptive planning](docs/adaptive.md)
- [Adaptive scheduling](docs/P6.md)
- [Automatic profile selection](docs/automatic.md)
- [Monthly window shadow evaluation](docs/window-shadow.md)
- [Choosing a monthly strategy in shadow mode](docs/strategy-shadow.md)
- [Risk-aware monthly shadow comparison](docs/risk-shadow.md)
- [Updating independent groups in shadow mode](docs/incremental-strategy.md)
- [Evaluate two preparation policies on a closed trace](docs/replay.md)

## Store and serve snapshots

- [Invoice-aware snapshots and preparation](docs/invoice-display.md)
- [Confirmed reads and source windows](docs/confirmed-reads.md)
- [Push delivery and polling fallback](docs/signal-plan.md)
- [Optional local AI and retraining](optional-ai/README.md)
- [From a forecast to a display](docs/architecture.md)
- [PostgreSQL and Redis](docs/storage.md)
- [Scheduler and execution engine](docs/scheduler.md)
- [Distributed monthly replay](docs/distributed.md)
- [Distributed execution](docs/cluster.md)
- [Observability and performance](docs/observability.md)

## Evaluate the evidence

- [CacheOnCue technical white paper](docs/white-paper.md)
- [Verification results by revision](docs/verification.md)
- [Reproduce a CacheOnCue result](docs/reproduction.md)

## Examples

- [PlanVisit sample](examples/PlanVisit.kt)
- [ASP.NET Core example](examples/aspnet/Program.cs)
- [Adaptive sample](examples/consumer/src/adaptive/kotlin/Adaptive.kt)
- [Automatic sample](examples/consumer/src/automatic/kotlin/Automatic.kt)
- [Distributed sample](examples/consumer/src/distributed/kotlin/Distributed.kt)
- [Forecast sample](examples/consumer/src/forecast/kotlin/Forecast.kt)
- [Guarded sample](examples/consumer/src/guarded/kotlin/Guarded.kt)
- [Kotlin inventory sample](examples/consumer/src/main/kotlin/Inventory.kt)
- [Replay sample](examples/consumer/src/replay/kotlin/Replay.kt)
- [Schedule sample](examples/consumer/src/schedule/kotlin/Schedule.kt)
- [Timing sample](examples/consumer/src/timing/kotlin/Timing.kt)
- [Java example](examples/java/src/main/java/Inventory.java)
- [NestJS inventory example](examples/nestjs/inventory.ts)
- [Jupyter tutorial](examples/python/cacheoncue.ipynb)
- [FastAPI inventory service](examples/python/inventory.py)
- [Standalone demo](examples/spring/compose.yml)
- [ForecastExecutionTest sample](framework/billing/src/test/kotlin/ForecastExecutionTest.kt)
- [Go inventory example](go/example_test.go)

## Studies and operations

- [RC92 architecture and dependency review](docs/rc92-audit.md)

- [Hybrid contract and conformance examples](conformance/README.md)
- [Go module version](go/VERSION)
- [Two-process storage test](integration/README.md)
- [Simulation guide](simulation/README.md)
- [Synthetic timing pilot](simulation/results/timing_summary.csv)
- [Project website](https://balus13.github.io/CacheOnCue/) · [Website source](website/index.html) · [Offline study explorer](site/index.html)
- [Profile the JVM](study/PROFILING.md)
- [Load test and Java comparison](study/README.md)
- [JVM tier and read costs](study/direct-tier.md)
- [Single-key optimization](study/shared-reads.md)
- [Concurrent JVM reads with striped storage](study/striped-reads.md)
- [Replay external transaction histories](validation/README.md)
- [Recorded results](verification/readiness/report.md)

## Project

- [Project lead](AUTHORS.md)
- [Citation](CITATION.cff)
- [Contributing](CONTRIBUTING.md)
- [Apache 2.0](LICENSE)
- [Build notes](RELEASE.md)
- [Rollback](ROLLBACK.md)
- [Security](SECURITY.md)
- [Dependencies](THIRD_PARTY.md)
