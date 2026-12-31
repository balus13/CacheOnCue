# Changelog

## v3.0.1 (in preparation)

Changes since [v3.0.0](https://github.com/balus13/CacheOnCue/releases/tag/v3.0.0)
include the following fixes from [#21](https://github.com/balus13/CacheOnCue/pull/21).

- Accept a slower check of the same revision in PostgresDisplay. Concurrent openings no longer fail with "Superseded display write". The newest check time is kept and older revisions are still rejected.
- Restore auto-commit after each transaction in ClusterQueue, DistributedCycle and InvoiceQueue, and scope the cluster isolation level to the transaction. Pools that do not reset returned connections now work.
- Stop counting invalidated background loads as failures in the Python and TypeScript caches, matching Go and .NET.
- Exercise concurrent display reads and restart recovery with PostgreSQL in CI ([#22](https://github.com/balus13/CacheOnCue/pull/22)).
- Add a prebuilt Spring Boot demo for Linux AMD64 and ARM64, with a localhost-only Compose configuration ([#23](https://github.com/balus13/CacheOnCue/pull/23)).
- Document registry installation and the independent Go module, and tighten publishing checks ([#17](https://github.com/balus13/CacheOnCue/pull/17), [#18](https://github.com/balus13/CacheOnCue/pull/18)).
- Launch the [project website](https://balus13.github.io/CacheOnCue/) and add search verification ([#19](https://github.com/balus13/CacheOnCue/pull/19), [#20](https://github.com/balus13/CacheOnCue/pull/20)).

## [v3.0.0](https://github.com/balus13/CacheOnCue/releases/tag/v3.0.0)

- Install the stable release from Maven Central, PyPI, npm or NuGet. See the [installation guide](docs/quickstart.md#install-from-a-registry).

- Check the JVM API at member level and test the .NET 10 library from a .NET 11 application.
- Build Python, npm, NuGet and Maven packages twice in isolated directories and compare hashes.
- Generate Kotlin and Java API documentation and verify disposable signatures for all 14 Maven modules.
- Record first-party component inventories and unsigned build evidence. Keep local builds private.
- Require a manual run on the reviewed v3.0.0 tag and environment approval for PyPI and NuGet.
- Keep Go on its independent /v2 module and npm on the cacheoncue package name.

## [v3.0.0-RC92](https://github.com/balus13/CacheOnCue/releases/tag/v3.0.0-RC92) (source pre-release)

- Align the SDK baseline with the Boot 4 API and add opt-in verification of signed GitHub PR merges.

- Support Spring Boot 4 exclusively. Move configuration, resources and tests into the Boot 4 starter.
- Fit numeric trees with the verified CatBoost CLI and remove Pillow and plotting dependencies from the Python training lock.
- Verify both exported classifiers against their Java ONNX predictions and check calendar scores separately.

- Add a local SDK archive without AI training dependencies, two CycloneDX inventories and full Apache license text in NuGet.

- Restore the frozen research files and verify their hashes during formatting checks.
- Separate saved snapshots from confirmed current data and measure complete screens across seven sources.
- Join concurrent revision repairs after missed updates. Exercise outage recovery and PostgreSQL scope isolation.
- Support preloaded images in the Helm pilot. Verify Spring Boot 4 and preserve the Go /v2 module.
- Compare 2.20.0 consumers with RC92 and expand formatting checks to examples, tests and optional AI.
- Keep baseline scheduling and the 90-day display limit unchanged.

## v3.0.0-RC91 (private development)

- Stress immutable group updates and verify monthly gross loss limits.

## v3.0.0-RC90 (private development)

- Cap potential lost hits per group before outcomes are known.

## v3.0.0-RC89 (private development)

- Recompute changed groups using immutable monthly strategy snapshots.

## v3.0.0-RC88 (private development)

- Reuse monthly dates and remove transient history slices from planning.

## v3.0.0-RC87 (private development)

- Measure planner CPU time and allocations with separate flight recordings.

## v3.0.0-RC86 (private development)

- Verify strategy costs and compatibility while retaining baseline scheduling.

## v3.0.0-RC85 (private development)

- Evaluate chronological strategy choices on two airports and reserved senders.

## v3.0.0-RC84 (private development)

- Detect shifts in return frequency and forecast dates before selection.

## v3.0.0-RC83 (private development)

- Choose a shadow strategy using three closed group reports.

## v3.0.0-RC82 (private development)

- Classify shortlist patterns from pre-cutoff histories and centers.

## v3.0.0-RC81 (private development)

- Port adaptive transfer margins to JVM with explicit shadow mode.

## v3.0.0-RC80 (private development)

- Verify risk shadow parity and retain baseline scheduling after holdout evaluation.

## v3.0.0-RC79 (private development)

- Compare frozen alternatives on Houston and New York departures.

## v3.0.0-RC78 (private development)

- Add conservative shadow comparison for irregular and concentrated histories.

## v3.0.0-RC77 (private development)

- Select one or two days by batch margin with baseline and peak safeguards.

## v3.0.0-RC76 (private development)

- Charge historical uncertainty before shortening a window.

## v3.0.0-RC75 (private development)

- Diagnose transfer losses and reserve two departure panels.

## v3.0.0-RC74 (private development)

- Document private shadow evaluation and keep scheduling defaults unchanged.

## v3.0.0-RC73 (private development)

- Validate shadow scoring and preserve cross-domain losses in regression checks.

## v3.0.0-RC72 (private development)

- Replay first departures and outgoing trust ratings from three pinned archives.

## v3.0.0-RC71 (private development)

- Limit daily overlap and reject infeasible baseline plans.

## v3.0.0-RC70 (private development)

- Flag group losses using only closed months available at the cutoff.

## v3.0.0-RC69 (private development)

- Score monthly window changes in shadow mode without exposing alternative dates.

## v3.0.0-RC68 (private development)

- Document paired window evaluation and verify private JVM candidate.

## v3.0.0-RC67 (private development)

- Enforce monthly accounting and sender group thresholds in source checks.

## v3.0.0-RC66 (private development)

- Score four reserved sender groups on the frozen monthly windows.

## v3.0.0-RC65 (private development)

- Measure JVM batch latency and allocation under full paired redistribution.

## v3.0.0-RC64 (private development)

- Verify calendar boundaries, tie handling and JVM parity with Python.

## v3.0.0-RC63 (private development)

- Add opt-in paired monthly windows for JVM callers.

## v3.0.0-RC62 (private development)

- Prepare private verification candidate with unchanged scheduling defaults.

## v3.0.0-RC61 (private development)

- Check paired outcomes and profile transfer time and memory.

## v3.0.0-RC60 (private development)

- Replay frozen policies on the reserved Stack Overflow sender sample.

## v3.0.0-RC59 (private development)

- Gate adaptive transfers on preceding closed months only.

## v3.0.0-RC58 (private development)

- Choose transfer width from historical coverage with exact tie handling.

## v3.0.0-RC57 (private development)

- Make paired window transfers invariant to shortlist order.

## v3.0.0-RC56 (private development)

- Audit demand calls, exposure and held-out performance without changing SDK defaults.

## v3.0.0-RC55 (private development)

- Fit chronological logistic and decision stump admission models.

## v3.0.0-RC54 (private development)

- Price useful hits, wasted preparations and scheduled days explicitly.

## v3.0.0-RC53 (private development)

- Pair each secondary date with one cancelled preparation.

## v3.0.0-RC52 (private development)

- Trade trailing days between keys without increasing total exposure.

## v3.0.0-RC51 (private development)

- Estimate missing-event probability and account for demand reads.

## v3.0.0-RC50 (private development)

- Audit segment decisions and reject unsupported timing changes.

## v3.0.0-RC49 (private development)

- Validate frozen policies on Wikipedia talk and recheck Super User.

## v3.0.0-RC48 (private development)

- Select the ensemble only from prior segment outcomes.

## v3.0.0-RC47 (private development)

- Evaluate a constrained median vote at unchanged load budgets.

## v3.0.0-RC46 (private development)

- Segment planned loads using only closed-month activity and coverage.

## v3.0.0-RC45 (private development)

- Partition every RC44 miss by event timing and legal coverage.

## v3.0.0-RC44 (private development)

- Audit forecast quality and preserve the RC38 runtime after external validation.

## v3.0.0-RC43 (private development)

- Check frozen alternatives on a held-out Super User interaction stream.

## v3.0.0-RC42 (private development)

- Measure an equal-cost veto without refilling budgets.

## v3.0.0-RC41 (private development)

- Measure two-observation calendar coverage without dispatch.

## v3.0.0-RC40 (private development)

- Compare stable recent median shifts with the incumbent window.

## v3.0.0-RC39 (private development)

- Test weekday recurrence with fixed monthly budgets.

## v3.0.0-RC38 (private development)

- Evaluate personal timing and eligible-key ordering against RC37. Retain the incumbent after both trials lost useful matches.

## v3.0.0-RC37 (private development)

- Preserve the Kotlin hits accessor, audit SDK consumers and check release evidence.

## v3.0.0-RC36 (private development)

- Reject the history gate after paired replay and move it out of the SDK.

## v3.0.0-RC35 (private development)

- Gate recent-history selection using completed paired observations.

## v3.0.0-RC34 (private development)

- Use rolling sums for adaptive timing and avoid repeated calendar allocation.

## v3.0.0-RC33 (private development)

- Separate expiry and clock effects in Kotlin stress measurements.

## v3.0.0-RC32 (private development)

- Verify source freshness, history scope and Spring review coverage.

## v3.0.0-RC31 (private development)

- Consolidate candidate evidence and enforce day-trial identity.

## v3.0.0-RC30 (private development)

- Review resolved dependencies and update the Boot 3 Reactor baseline.

## v3.0.0-RC29 (private development)

- Attribute latency on the slowest individual requests and audit scheduler lag.

## v3.0.0-RC28 (private development)

- Evaluate frozen policies on two independent temporal activity streams.

## v3.0.0-RC27 (private development)

- Veto uneconomic loads under explicit benefit and waste assumptions.

## v3.0.0-RC26 (private development)

- Separate sparse activity and offer provisional dates for two consistent months.

## v3.0.0-RC25 (private development)

- Detect a decline in timing coverage between closed cohorts.

## v3.0.0-RC24 (private development)

- Select optional window centers using closed calendar cohorts.

## v3.0.0-RC23 (private development)

- Analyze partial and verified recovery trials without changing a running test.

## v3.0.0-RC22 (private development)

- Add opt-in window timing after selection and paired checks for 84 months across 20 input orderings.

## v3.0.0-RC21 (private development)

- Recommend Boot 4, retain the Boot 3 compatibility starter and verify the Spring consumer boundary.

## v3.0.0-RC20 (private development)

- Combine local regression evidence and preserve explicit release blockers.

## v3.0.0-RC19 (private development)

- Check public JVM members across releases and document the deployment boundaries.

## v3.0.0-RC18 (private development)

- Verify live Prometheus storage series, rules and Grafana panels on loopback.

## v3.0.0-RC17 (private development)

- Exercise six SDKs against a reproducible trace and verify compatibility.

## v3.0.0-RC16 (private development)

- Compare fixed and reduced budgets on previously unused calendar periods.

## v3.0.0-RC15 (private development)

- Add opt-in ranking for changes in recent behavior and a bounded window recommendation.

## v3.0.0-RC14 (private development)

- Default the demo to Boot 4 and detect new dependency matches on either Spring line.

## v3.0.0-RC13 (private development)

- Separate scheduling, queue and HTTP delays and detect interrupted recovery trials.

## v3.0.0-RC12 (private development)

- Add optional per-key window ranking and compare eleven replay windows.
- Skip obsolete background loads when a newer durable revision is already visible.
- Separate recovery failure types and verify revision ordering across Redis restarts.

## v3.0.0-RC11 (private development)

- Add a separate Spring Boot 4 starter and distinguish scheduled refresh from hot-tier recovery.

## v3.0.0-RC10 (private development)

- Add calendar-aware shortlist ranking and extend verification of storage, alerts and resolved dependencies.

## v3.0.0-RC9 (private development)

- Document the architecture, measured trade-offs and remaining verification gates.

## v3.0.0-RC8 (private development)

- Add a private Helm chart, opt-in storage telemetry and recovery alerts.

## v3.0.0-RC7 (private development)

- Validate on an independent transaction panel with monthly paired comparisons.

## v3.0.0-RC6 (private development)

- Offer opt-in uncertainty discounts for sparse prefetch histories.

## v3.0.0-RC5 (private development)

- Benchmark warm reads across four implementations at matched working set sizes.

## v3.0.0-RC4 (private development)

- Check all SDK measurement cells for behavioral and performance regressions.

## v3.0.0-RC3 (private development)

- Exercise bounded retention and repeated recovery across six clients.

## v3.0.0-RC2 (private development)

- Add per-key Kotlin diagnostics and strengthen dependency and history checks.

## v3.0.0-RC1 (private development)

- Keep the Go SDK at 2.29.0 on /v2 while staging the other five SDKs for private evaluation.

## v2.29.0 (private development)

- Check private build settings and support a bounded 24-hour recovery run.

## v2.28.0 (private development)

- Compare admission with a walk-forward logistic baseline at matched load counts.

## v2.27.0 (private development)

- Extend chronological evaluation to a held-out MovieLens 2004 period.

## v2.26.0 (private development)

- Add wide workloads up to 1024 concurrent readers with per-process checkpoints.

## v2.25.0 (private development)

- Avoid redundant TypeScript LRU promotion on repeated reads.

## v2.24.0 (private development)

- Defer refresh bookkeeping on Python and Go hits.

## v2.23.0 (private development)

- Reuse completed .NET hit tasks and skip redundant LRU moves.

## v2.22.0 (private development)

- Verify single-key recovery after a loader error across six SDKs.

## v2.21.0 (private development)

- Exercise all six SDKs against a deterministic extended freshness trace.

## v2.20.1 (private development)

- Run the Verify matrix in a private local checkout when hosted runners are unavailable.

## v2.20.0 (private development)

- Audit all six SDKs on a reproducible concurrent read and invalidation workload.

## v2.19.0 (private development)

- Add opt-in adaptive eviction driven by bounded key-only history.

## v2.18.0 (private development)

- Reuse striped nodes on replacement and allocate backing indexes lazily.

## v2.17.0 (private development)

- Size striped memory from expected parallel readers and add 8–32 thread hit benchmarks.

## v2.16.0 (private development)

- Use direct tier inspection and maintain backing recency independently of diagnostic reads.

## v2.15.0 (private development)

- Reuse resident entries for striped hits and maintain both LRU orders with a single key lookup.

## v2.14.0 (private development)

- Add opt-in striped JVM memory storage for concurrent reads with per-stripe LRU eviction.

## v2.13.0 (private development)

- Speed up repeated JVM memory reads and add shared-cache latency, throughput and allocation benchmarks.

## v2.12.0 (private development)

- Add optional probability-based monthly prefetch selection, automatic break-even thresholds and paired source-load evaluation.

## v2.11.0 (private development)

- Add optional personal date adjustments and monthly return probability estimates with chronological evaluation.

## v2.10.0 (private development)

- Add per-cohort monthly model selection and empirical prediction intervals. Keep existing scheduling and SDK defaults unchanged.

## v2.9.0 (private development)

- Add optional cohort calibration for first-event dates, with a chronological evaluation against 2.8.0. Existing defaults are unchanged.

## v2.8.0 (private development)

- Add opt-in monthly window centering, paired validation and boundary tests. Keep the original point forecast unchanged.

## v2.7.0 (private development)

- Avoid coroutine setup on fresh blocking reads in the JVM runtime. Keep the custom cache fallback and add regression coverage.

## v2.6.0 (private development)

- Add local SDK launch instructions to the site and assemble an offline private kit with SHA-256 verification.

## v2.5.0 (private development)

- Add six local quickstarts, a Python smoke example and JVM model selection guidance.

## v2.4.0 (private development)

- Add offline dependency, workflow, attribution privacy and credential-pattern checks.

## v2.3.0 (private development)

- Exercise ten Redis outages and recoveries under scheduled loopback traffic.

## v2.2.0 (private development)

- Compare single-key Java reads with Caffeine, Guava and a separate Redis loopback path.

## v2.1.0 (private development)

- Add an opt-in JVM cadence predictor and compare it with the monthly estimator on both rolling holdouts.

## v2.0.0 (private development)

- Pin the reviewed SDK sources and verify local package inventories.
- Migrate Go consumers to the v2 module path. Preserve the v1 wire contract and JVM signatures.
- Document migration, rollback and private evaluation.

## v1.9.0 (private development)

- Evaluate the monthly predictor against two independent chronological transaction histories.

## v1.8.0 (private development)

- Profile JVM hit, refresh and invalidate-read paths with isolated JMH and JFR runs.

## v1.7.0 (private development)

- Compare Java demand reads and controlled prefetch against Caffeine and Guava using an admitted fixture key.

## v1.6.0 (private development)

- Add matched JVM baselines and six-language load experiments with latency distributions and process memory.

## v1.5.2 (private development)

- Avoid the redundant explicit foreground start and skip unused retry bookkeeping on JVM.
- Keep explicit Java IO dispatch after the paired performance review.

## v1.5.1 (private development)

- Reject late Python results, normalize pending bounds and obsolete claims, and validate job windows.
- Make background refresh opt-in across clients. See docs/parity.md for migration.
- Lock SDK and NestJS npm dependencies.

## v1.5.0 (private development)

- Add a .NET 10 SDK with shared asynchronous loads, bounded local storage and background refresh.
- Use the JVM engine for optional HTTP admission and check the common freshness trace.
- Build a private NuGet package and exercise two consumers including an ASP.NET Core inventory service.

## v1.4.0 (private development)

- Add a private Node.js TypeScript SDK with bounded local caching, shared requests and cancellation.
- Support HTTP admission against the JVM engine and share the cache conformance trace.
- Exercise a NestJS inventory controller over loopback with lifecycle and invalidation checks.

## v1.3.0 (private development)

- Add a standard-library Go SDK with bounded local snapshots, shared loads and background refresh.
- Support optional HTTP planning and admission with the JVM Prediction Engine.
- Exercise the common cache trace, concurrent operations and a fixed-clock JVM integration.

## v1.2.0 (private development)

- Add a Python 3.11+ asyncio SDK with bounded local storage, coalesced loads, background refresh and invalidation.
- Verify HTTP planning and dispatch against the JVM engine with a controlled clock.
- Include a FastAPI inventory service and an executable Jupyter tutorial.
- Keep the existing Kotlin and Java runtime API unchanged.

## v1.1.0 (private development)

- Add an optional JVM Prediction Engine with a typed gRPC service and HTTP ProtoJSON endpoints.
- Reuse monthly prediction, cohort timing and traffic guards for server-side planning.
- Share revision checks and cycle and hourly admission limits between transports.
- Add a deadline-bound JVM worker client, integration tests and a loopback CLI replay.
- Keep snapshot values and source access local. The engine has no durable dispatch ledger.

## v1.0.0 (private build)

- Support Kotlin and Java on JDK 17 and 21 with one shared JVM runtime.
- Provide Java blocking and asynchronous operations, snapshot observation and guarded preparation.
- Verify 30 schedule, admission and freshness cases against a separate Python reference.
- Use English policy identifiers in the synthetic replay. See the [policy table](simulation/README.md) before importing older CSV exports.
- Keep the RC6 public JVM signatures. No external publication.

## v1.0.0-RC6 (private release candidate)

- Define the hybrid runtime boundary and versioned schedule and admission rules.
- Verify shared synthetic fixtures in Kotlin, Java and an independent Python reference.

## v1.0.0-RC5 (private release candidate)

- Add blocking and asynchronous Java access to the JVM cache and guarded planner.
- Exercise the Java-only consumer against local Maven artifacts.

## v1.0.0-RC4 (private release candidate)

- Separate subscription state, cluster policy and distributed replay accounting.
- Add a Kotlin entry point for guarded preparation and explicit snapshot freshness.
- Verify formatting, static analysis, integration and the private candidate archive.

## v1.0.0-RC3 (private release candidate)

- Support a shared Lettuce connection with bounded operations and automatic recovery.
- Apply source budgets at dispatch and expose diagnostics for failed attempts.
- Use suspending Spring management endpoints.

## v1.0.0-RC2 (private release candidate)

- Keep traffic decisions through planning and reuse corrected cohort fits.
- Notify observers on eviction and in-flight completion, and filter expired emissions.

## v1.0.0-RC1 (private release candidate)

- Freeze the documented Kotlin/JVM interface at the v0.16.0 baseline across eleven modules.
- Align the example dependencies and local Maven coordinates with 1.0.0-RC1.
- Rebuild from the source ZIP and compare binaries, sources and dependency descriptors.
- Document installation, migration, rollback and the boundaries of the synthetic evidence.

## v0.16.0-SNAPSHOT (private development baseline)

- Compare source traffic with a paired demand-only baseline before choosing a profile.
- Share per-cycle and hourly preparation quotas across concurrent batches in one JVM.
- Expose opt-in Spring revision reuse with strict verification by default.
- Exercise fixed-rate HTTP traffic during Redis loss and recovery, plus writer replacement under pool pressure.

## v0.15.0-SNAPSHOT (private development baseline)

- Compare four cache policies on identical seeded reads and version changes across seven sources.
- Measure JVM read latency through a single-source slowdown and recovery.
- Validate the archived study, repeat a small deterministic workload in CI and document release gates.
- Keep production APIs unchanged.

## v0.14.0-SNAPSHOT (private development baseline)

- Add opt-in Spring Boot auto-configuration for a tiered UTF-8 snapshot cache.
- Bind age, refresh, timeout, capacity and Redis settings with validated defaults.
- Provide token-protected refresh, invalidation and counters plus an Actuator health indicator.
- Exercise a standalone application with disposable PostgreSQL and Redis instances and Compose.

## v0.13.0-SNAPSHOT (private development baseline)

- Journal reads and source changes in PostgreSQL with event deduplication and a writer barrier.
- Stream ordered pages through both cache policies and checkpoint completed shards.
- Merge counts before selecting one profile and verify recovery after a process or database restart.
- Add a distributed consumer and an opt-in two-million-event PostgreSQL fixture.

## v0.12.0-SNAPSHOT (private development baseline)

- Record foreground demand and periodically select a profile from closed source-months.
- Veto stale repeat reads, pause unsafe preparations and allow later recovery.
- Persist the latest decision per namespace, source and zone with atomic PostgreSQL updates.
- Export decision and replay metrics through Micrometer and add a Grafana dashboard.

## v0.11.0-SNAPSHOT (accepted private baseline)

- Evaluate Economy and Coverage against the same closed source-month using isolated runtime caches.
- Track stale first openings separately from repeat reads and include unused preparations in costs.
- Feed paired results directly to the source guard and share profile settings with live planning.
- Add a runtime dependency from the adaptive module to core and an independent replay example.

## v0.10.0-SNAPSHOT (accepted private baseline)

- Persist immutable monthly cohort evidence in PostgreSQL with retention and restart checks.
- Select a profile using paired replay results and explicit source quality limits.
- Pause preparation for affected sources on outages or missing history.
- Run a four-million-key planner fixture and pin top-level JVM API signatures.

## v0.9.0-SNAPSHOT (accepted private baseline)

- Add opt-in cohort timing, bounded drift correction and change-aware preparation.
- Rank jobs under shared source and hourly limits with explicit skip reasons.
- Compare two policy profiles with v0.8 and on-demand reads on paired synthetic traces.

## v0.8.0-SNAPSHOT (accepted private baseline)

- Instrument lookups, actual source calls, forecast outcomes and durations with Micrometer.
- Propagate OpenTelemetry trace context across detached loads and add a Prometheus example.
- Include runtime and forecast dashboards, seeded comparisons and a latency report.

## v0.7.0-SNAPSHOT (accepted private baseline)

- Coordinate source limits, leased jobs, renewals, retries and overload pauses through PostgreSQL.
- Support opt-in bounded revision reuse, cross-node reconciliation and strict reads by default.
- Verify node loss, stale claims, remote invalidation and shared limits with multiple JVMs.

## v0.6.0-SNAPSHOT (accepted private baseline)

- Add a JDBC snapshot ledger and a loopback Redis adapter with bounded TTL.
- Promote fresh snapshots, fence superseded writes and coalesce local source requests.
- Measure storage outcomes and exercise expiry, outages and concurrent invalidation on real servers.

## v0.5.0-SNAPSHOT (accepted private baseline)

- Dispatch bounded preparation waves independently per source with backoff and overload pauses.
- Deduplicate plans, cancel pending jobs and expose queue metrics.
- Restore a local checkpoint and exercise process interruption and replay.
- Verify the adaptive planner and scheduler together in a standalone Maven consumer.

## v0.4.0-SNAPSHOT (accepted private baseline)

- Add optional feedback-driven estimator selection, drift detection and bounded date correction.
- Compare prefetch windows and allocate a shared planning budget across cohorts per source.
- Expose decision evidence and replay a synthetic comparison against a fixed policy.

## v0.3.0-SNAPSHOT (accepted private baseline)

- Add interchangeable monthly estimators, cutoff-aware event revisions and optional visit bands.
- Group forecasts by isolation domain, date, zone and band. Support incremental updates and bounded streaming.
- Resolve preparation windows per batch and verify the independent forecast consumer.
- Compare forecasts on held-out synthetic months and check batching for four million synthetic assignments.

## v0.2.0-SNAPSHOT (accepted private baseline)

- Add generic Kotlin/JVM contracts, a coroutine runtime and an optional billing planner.
- Coalesce concurrent requests, observe refreshed values and fence late responses after invalidation.
- Verify a separate inventory application against locally built Maven artifacts.
- Retain the v0.1 reference implementation and its independent verification path.

## v0.1.0

- Forecast visits from payment dates and schedule preparation within per-source budgets.
- Read hot or durable snapshots with generation checks. Exercise invalidation and recovery with local PostgreSQL and Redis test processes.
- Compare five adaptive policies under stable demand, outages and drift. Report wrong versions alongside cache credit and source calls.
- Verify seven reproducible JARs, the sample forecast and saved study summaries. See the [reproduction guide](docs/reproduction.md).
- Use the Kotlin namespace `example.cacheoncue`. Earlier evaluation builds used `example.demandcache`. Rebuild clients after updating imports.

The [release notes](RELEASE.md) describe the scope and limitations of this source distribution.
