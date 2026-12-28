# Upgrade rehearsal from 2.20.0 to 3.0.0-RC92

Keep a separate checkout of 2.20.0 and its configuration. Use isolated
test data and a separate cache namespace. Keep the existing planning
policy during the first comparison. Follow the [six SDK examples](quickstart.md)
and verify reads, expiry, invalidation and shutdown before changing forecasts.

| Consumer | Candidate to test | Check |
| --- | --- | --- |
| Kotlin | JVM 3.0.0-RC92, JDK 17 or 21 | Run the inventory and forecast examples |
| Java | Same JVM modules | Run the blocking client and conformance trace |
| Python | Local wheel 3.0.0rc92 | Use a fresh virtual environment and check two reads share a load |
| Go | Local 2.29.0 replacement | Keep github.com/balus13/CacheOnCue/go/v2 and run the external consumer |
| TypeScript | Private 3.0.0-RC92 tarball | Test the locked NestJS consumer and teardown |
| C# | Local CacheOnCue 3.0.0-RC92 package | Test ASP.NET Core with the .NET 10 SDK |

Migrate Spring hosts to [Boot 4](spring.md) before installing this starter.
Remove any earlier CacheOnCue starter from the classpath. The API inventory
and example builds cannot establish binary compatibility for every client.
Recompile downstream applications and run their own tests.

## Before switching traffic

1. Compare both versions on the same synthetic inputs. Test authorized reads,
   expiry, a write followed by invalidation, and a missed notification.
   Record source calls and display latency separately from freshness.
2. Rebuild with the Boot 4 starter and remove the old starter. The 13 common
   JVM modules differ in generated comparator classes and a synthetic
   constructor for `ProbabilityPrefetch`. Recompile any client that relies
   on these details. Keep the previous binaries available for rollback.
3. Keep the Go import path `github.com/balus13/CacheOnCue/go/v2`. The Go
   module keeps its own version. On .NET, consume the same net10.0 library
   in both .NET 10 and .NET 11 applications.
4. Verify the [installed SDK examples](quickstart.md) and compare the
   [local release builds](sdk-preview.md#release-rehearsal). Keep the
   existing scheduler disabled in the trial namespace if the original
   system still owns production refreshes.
5. If an authorization check fails, a payment reads an outdated revision
   or recovery exceeds the application's budget, stop the rollout.
   Restore the previous deployment and its isolated namespace, reconcile
   invalidations and verify a confirmed read before resuming refreshes.

## What changes the forecast

The [paired report](../validation/rc37-comparison.csv) counts a useful
preparation when the observed day lands within the planned window.
The denominator is 9,510 preparations across 17 panels of six months each.
The 90,536 demand events are a separate count.

| JVM policy | Useful | Useful share | Change in useful count from preceding row |
| --- | ---: | ---: | ---: |
| 2.20.0 auto-2 | 6522 | 68.58% | — |
| RC37 auto-2 | 6522 | 68.58% | 0 |
| RC37 planByHistory | 7131 | 74.98% | +609 |
| Plus suggestedCenter | 7194 | 75.65% | +63 |
| Use activityCenter with the suggestion | 7200 | 75.71% | +6 |

The common policy used the same 2.20.0 Replay.kt driver at 21563266b5b3d018cc71b35004aaf9c9717faaa6
against each predictor. All 17 output pairs matched byte for byte.
The extended RC37 replay used seed 212 and checked equal counts per month.
History selection can change which keys are prepared. The last two rows
adjust dates for those keys. The total 7.13 percentage point difference
belongs to the combined optional policy. It measures historical replay
precision. Panels share data sources and the results cannot establish a
production hit rate or a benefit for independent populations.

For reproduction, follow the [replay instructions](../validation/README.md)
with the same three prior and six evaluation periods. Save stdout from the
common driver as base-DATASET.log and current-DATASET.log in one directory
and the extended driver as DATASET.out in a second. Run
`python3 validation/check_comparison.py PAIRED_DIR EXTENDED_DIR` from the
root. Without arguments the check validates the frozen summary against
windows.csv and recorded totals. See the [Kotlin timing controls](../study/README.md#rc37-clock-and-gc-controls)
for the separate performance comparison.

## Rollback

Compare the optional policy in shadow mode first. Record useful and wasted
loads, source traffic and demand latency by source. If traffic exceeds the
existing budget or latency regresses, stop speculative dispatch, reconcile
pending claims and restore the previous planner. For an SDK rollback,
restore the saved artifacts, configuration and namespace, then rerun the
same read and invalidation checks. Keep [Mac evidence](macos.md) pinned to
its tested commit. Do not combine runs across revisions.

## Binary migration trial, December 25

The baseline was feature/v2.20.0 at 05a97d22fd24b7a3f4ed90aff11219460c078ac5.
Build the thirteen shared modules in each checkout. Neither Spring starter
is part of this comparison. For the RC92 checkout keep Boot 4 only.
With a JDK on PATH and JAVA_HOME set, run both checks independently.

```bash
bash scripts/upgrade_consumers.sh /path/to/2.20.0 /path/to/kotlin-tools
python3 scripts/compare_jvm.py /path/to/2.20.0 --common
```

Use the project's pinned Kotlin 2.1.21 compiler tools and coroutines 1.8.0.
The first check compiles against 2.20.0 once. The original Java and Kotlin
inventory consumers, the billing forecast and the additional ranking probe
all passed against both sets of JARs without recompilation. The ranking
probe calls ProbabilityPrefetch.fit and plan with default arguments.

The second check deliberately exits nonzero. It found 322 additions and
seven removed bytecode entries in prediction. Six entries belong to the
two compiler-generated inline comparators in ProbabilityPrefetch.plan
(class, constructor and compare for each). The other is the synthetic
bridge to the private constructor, whose descriptor gained a day-weight
array. No other removed entries were reported. Do not link to generated
implementation classes or infer universal binary compatibility from these
four examples. Test existing host binaries before rollout. The reviewed
RC92 declaration baseline is a separate check.

### Upgrading an existing JVM application

| Change | Entries removed | How to check your application |
|---|---:|---|
| Two generated inline comparators | 6 | Search reflection configuration, saved class names and shrinker rules for references to generated comparator classes. Replace those references with calls to the public planner. |
| Synthetic constructor bridge | 1 | Use the public factory. Review generated call sites and any reflective constructor access before switching jars. |

Keep the original 2.20.0 binaries and a copy of the dependency lock. First
run the existing consumer without recompiling against the new runtime.
Exercise both default and explicit planner arguments. Then compile and
run the same scenarios against RC92. On a linkage error, restore the
previous dependency set as a unit and capture the failing method descriptor.
Do not suppress the seven removals in a strict compatibility report.

The Boot 4 starter declares a Gradle capability that a Maven POM cannot
represent. Use just one Spring starter. Exclude legacy starter artifacts from transitive dependencies.

### Replaying 2.20.0 SDK tests

Use a clean full clone containing commit `cbac9163b512095238f341bd2a59ff74f1c8147b`.
Build the current TypeScript and .NET SDKs first. Use Python 3.11 or later
with the example extras, Go with the race detector, Node 22 or later and .NET 10.

```bash
bash scripts/verify_typescript.sh
bash scripts/verify_dotnet.sh
python3 scripts/upgrade_sdks.py
```

The replay uses the old Python and TypeScript tests, Go test sources and
C# console project. It updates only the C# dependency version in that project.
At the RC92 base, 15 Python tests, 10 Node tests, the Go race run and the
C# checks passed. The Protobuf declarations match 2.20.0 after ignoring
whitespace. These checks cover the tested calls only. The seven JVM removals
described above still appear in the strict cross-major comparison.

For a comparison between two Boot 4 builds, run
`python3 scripts/compare_jvm.py /path/to/previous-build` after building
both sets of 14 module JARs. The `--common` option compares the 13 shared
modules when the older build has a different Spring starter.
