# Verification record

**Current scope.** Only Spring Boot 4 is built. The current trainer uses a
standalone CatBoost executable. Earlier notes on Boot 3, historical package
counts and the Python CatBoost environment describe previous snapshots.
See [current policy](../SECURITY.md#stable-verification-scope).


## Stable 3.0.0

The [stable release](https://github.com/balus13/CacheOnCue/releases/tag/v3.0.0)
uses commit `2cdd682`. See the [published packages](quickstart.md#install-from-a-registry)
and [release verification procedures](sdk-preview.md#release-rehearsal).
The [RC92 measurements](#rc92-readiness) cover their recorded commits,
including the 24.13-hour run at `87a6741`. They do not establish a new
24-hour run on the stable tag.

## Historical trials

The early results below describe individual development snapshots.
Hosted results are listed separately by commit. Use clean clones for each verification step.

| Snapshot | Procedure | Observation |
|---|---|---|
| 2.20.1 | scripts/local_verify.py, JDK 17 | Cluster timeout on a busy host. Repeated from storage verification through source packaging with unchanged limits. Passed. |
| 2.20.1 | JDK 21 | Tests, engine integration, package checks, formatting and diagnostics passed. Notebook TCP kernel was unavailable. All five code cells passed in-process. Docker Compose was unavailable. |
| 2.21.0 | bash study/parity.sh | All six consumers returned expected generations for 2,048 operations and 1,250 loads each. |
| 2.22.0 | SHARED_TEST=yes bash study/sdk-audit.sh | Six clients passed 20 waves of 128 readers with exactly one failed initial load and 20 successes. |
| 2.23.0 | bash study/hot-dotnet.sh | The single-key hit path dropped from 72 to 0 allocated bytes per hit on the measuring thread. |
| 2.24.0 and 2.25.0 | Native suites | Python cache tests, Go vet and race tests, TypeScript tests and NestJS example passed. Speedup is unmeasured. |
| 2.26.0 | [Wide measurements](../study/wide.csv) | Six clients passed on retry. The initial Kotlin failure remains unexplained. |
| 2.27.0 and 2.28.0 | [Offline forecasts](../validation/README.md) | Eight windows. Prior outputs were unchanged after excluding the additional logistic row. |
| 2.29.0 | python3 scripts/private_audit.py | Local inventory passed. Separate negative controls rejected write permissions, retained checkout credentials, disabled Gradle URL validation and a new NuGet dependency. |

## Historical checks for 2.x

See [RC92 results](#rc92-readiness) for subsequent runs.
- Verify the complete packaged candidate in a clean environment with Docker and a working Jupyter kernel.
- Complete a continuous 24-hour recovery run with 720 cycles per mode. Verify the entire log with the same cycle count.
- Resolve unexpected Kotlin counts before using wide results for capacity planning.
- Review dependency advisories and full history separately. Offline file signatures and dependency pins provide limited coverage.

## RC2 checks

The NestJS demo now pins 11.2.15. Its npm audit count fell from four high and
two moderate findings to zero. The SDK lockfile also returned zero. The HTTP
example passed. Compose configuration validation passed without starting Docker.
The local history check covered 968 objects in the reconstructed development
history before RC2. The complete upstream history remains unverified.
The Kotlin driver records the first mismatch by key, operation, expected count,
observed count, previous-read gap and operation duration. Timing includes this
instrumentation and is not directly comparable with the earlier trial.

## RC3 through RC9

| Snapshot | Evidence | Scope |
| --- | --- | --- |
| RC3 | [Retention and recovery](../study/README.md) | All six passed the memory guard. Ten minutes of Spring traffic included 15,000 requests in each of healthy, Redis outage and restored phases. Zero errors, timeouts and source calls. Used earlier JVM binaries before RC8 dependency changes. |
| RC4 | [Load comparison](../study/rc4-load.csv) | All 24 cells passed the regression screen. The six consumers agreed on the deterministic trace. |
| RC5 | [Working sets](../study/working-set.csv) | Warm hits on earlier JVM libraries, four readers and four working sets. |
| RC6 | [Optional cautious policy](probability-prefetch.md) | Compared eight windows. Prior replay rows were unchanged. |
| RC7 | [Independent replay](../validation/journey.txt) | Both frequency and logistic had more hits at equal load. |
| RC8 | [Pilot](../deploy/README.md) | Helm lint and both renders passed. Spring, storage, cluster and Lettuce checks passed locally. Live Kubernetes, Prometheus rule evaluation and Grafana display remain open. |
| RC9 | [Technical white paper](white-paper.md) | Consolidated the measured trade-offs and limits of each experiment. |

The instrumented Kotlin run completed 960,000 reads at 128 to 1,024 workers
with 96,000 source loads. The original mismatch did not recur. Its cause is open.
After the RC8 JDBC, Micrometer and OpenTelemetry updates the local Maven check
found zero explicit version matches among 25 external coordinates. See
[security scope](../SECURITY.md) for omissions.

## RC10

Three instrumented Kotlin trials at 128, 256, 512 and 1,024 workers completed
2,880,000 reads and exactly 288,000 loads. The driver now captures the previous
verification time and wall-clock readings around a mismatch. The freshness
contract requires an extra load after clock rollback or expiry. Neither event
can be established from the original failure log. The cause remains open.

Helm 3 lint, both render modes and strict server dry runs against a disposable
Kubernetes 1.32.3 API server with etcd passed for the Deployment, Service and
NetworkPolicy. No workloads were scheduled. Promtool 2.53.3 parsed all three
rules and passed firing and recovery tests. Docker could not bind a Unix socket
on this host. The [resolved dependency review](../SECURITY.md) still has open
Spring findings. Hosted verification needs a full upstream checkout.

[Calendar ranking](../validation/README.md) was compared with the default on
60 paired months. The eight earlier control runs reproduced their prior outputs
after removing the new rows and optional monthly diagnostics.

## RC11

Boot 4 uses a separate artifact. The Boot 3 artifact retains its original
public declarations. Both compile the same management and configuration
sources with adapters for the two health and JDBC packages. An initial
Boot 4 run returned HTTP 500 on an unauthorized DELETE because Reactor
3.4.1 lacked a context propagation hook. Pinning Reactor Core 3.8.9 restored
the expected HTTP 401. Keep this check alongside the positive refresh and
invalidation cases. See the [consumer comparison](../SECURITY.md).

The RC9 soak stopped in interval 90, after 67,500 offered requests. The last
interval recorded 769 mismatches or request errors and one source call.
The original harness grouped response failures and changed values together.
An accelerated test on the original fixture confirmed that a read after
the refresh boundary can initiate a new snapshot. The original refresh
interval of 15 minutes conflicts with the invariant of a constant value
for 24 hours. The recorded counters alone cannot classify each failed read.

RC11 separates the two contracts. Run `python3 integration/probe.py --refresh`
to check the initial value, the triggering read, the next revision and the
exact source count at a three-second interval. The [recovery test](../study/README.md)
sets both ages to 96 hours in its child process only, retaining strict checks
on response contents, tier and source count. Its result describes a warm
snapshot. A full day with regular background refresh remains unverified.

## RC12

An accelerated outage test exposed a redundant source call, a revision
conflict and a background failure. A deterministic storage test commits a
newer revision during a hot read. Before the fix it observed two source
calls instead of one. A queued refresh now reads the durable head before
starting the load and skips a superseded revision. The conditional write
still guards against updates after this check. A concurrent writer can
still win during the load.

A separate simulated day exercised 96 quarter-hour refreshes with 32
readers and 48 hot evictions. It required 97 source calls including the
initial fill. Neither this test nor accelerated refresh traffic establishes
24-hour stability.

The [history replay](../validation/README.md) recorded 5,708 useful
preparations out of 7,529 versus 5,413 with calendar ordering. Complete
Journey contributed 241 of the 295 additional hits. Two windows regressed.
The new ordering remains opt-in. Reordering ties tests sensitivity to
input order, without adding independent observations.

JDK 17 and JDK 21 each passed 249 tests without skips. Three wide Kotlin
trials completed 2,880,000 reads with 288,000 source loads. The historical
count discrepancy did not recur and remains unexplained. Go passed three
race-enabled runs. Local .NET, TypeScript, Python and JVM consumers passed,
including the four engine bridges. The five notebook code cells passed
in-process. A separate TCP kernel failed during ZeroMQ address resolution
on this host.

Both Spring Boot 3 and 4 completed 9,000 stable-snapshot reads each with
the process-wide reference value. There were no errors, timeouts or
additional source calls during measured traffic. Boot 3 also completed
a three-phase accelerated refresh check with 1,800 reads.

With Boot 4, PostgreSQL and Redis, the [32-cycle refresh test](../verification/refresh-rc12.csv)
completed 57,600 reads across 96 intervals, with 38,359 hot hits, 19,241
durable hits and 320 source calls including initial fill. No ordering,
conflict, database or background failure was observed. The largest interval
p99 was 508.211 ms including scheduling delay on a shared host. These
measurements exercise correctness and do not establish a latency target.

### Interrupted RC11 baseline

The [RC11 warm-snapshot trial](../verification/rc11-incomplete.csv) passed
the former 15-minute boundary but stopped at interval 128 of 8,640 after
96,000 offered reads. With Redis online, revision reuse off and 120 requests
per second, 16 requests timed out. The client queue p99 was 5,414.602 ms
and the scheduled response p99 was 5,556.254 ms. The interval recorded
1,199 hot hits for 1,200 offered reads and zero source calls. The shared
host was also building software. The counters cannot attribute the stall
to a specific component. Retain the five-second request timeout and repeat
the full trial with the RC12 driver. No 24-hour pass is claimed.

## RC13

The RC12 day trial ended without a completion record after 40 intervals
and 30,000 offered reads. No timeouts, errors or source calls were recorded
in those intervals. Its cause is unknown. The [new runner](../study/README.md)
keeps one trial per checkout, separates scheduling delays and checks read
counts. Validator controls reject truncation, timeouts, unexpected loads,
missing reads and invalid latencies. A legacy complete two-minute fixture
also passed. No shortened test closes the 24-hour requirement.

## RC14

Both isolated Spring demo lines passed. The default demo and final CI
fixture use Boot 4. The [combined dependency check](../SECURITY.md)
correctly failed on the Boot 3 graph. The reconstructed local history
scan found no signature matches, with full upstream history still open.

## RC15

The prediction tests passed, including recent reversals, sparse histories,
calendar bounds and disabled radius. The JVM API change is additive on
ProbabilityPrefetch only. The exploratory recent-history ordering lost seven
hits at equal budget on the eleven RC12 slices. It remains opt-in. Keep
the RC12 ranking as the comparison point for fresh time periods.

## RC16

[Paired replay](../validation/README.md) reproduced the original controls
and added twelve previously unscored months. The extra periods do not
constitute a new independent corpus. No default change was justified.

## RC17

All six SDKs passed both [parity traces](../study/README.md). Each
executed 4,096 operations, including 1,250 origin calls on the original
trace and 1,024 on the boundary trace. Each passed the shared-key check
with 21 source calls. Go ran with the race detector. These are correctness
checks, without latency guarantees.

## RC18

The Boot 4 demo exposed storage counters with management disabled. A real
Prometheus 2.53.3 scrape returned four dashboard series and evaluated three
rules. Promtool passed firing and recovery tests. Grafana 13.4.1 could
not start its Prometheus plugin because Unix sockets were unavailable.
Grafana 11.6.16 provisioned the dashboard and proxied four live queries.
Headless Chromium 156 rendered all four time-series charts. At the initial
default interval the charts were empty until refresh. Matching the local
one-second scrape interval allowed earlier rendering.

Helm lint, both render modes and strict Kubernetes server dry runs passed.
Compose configuration passed. The host denied Unix socket creation.
Container execution and a scheduled cluster workload remain open.

## RC19

The top-level baseline covers 245 JVM declarations. The additional
`python3 scripts/compare_jvm.py /path/to/built-RC12-checkout` check uses
javap on both sets of fifteen JARs, including nested classes. It retained
3,554 public declarations and members and added planByRecentHistory and
suggestedRadius on ProbabilityPrefetch. This comparison does not establish
Kotlin metadata compatibility, semantic equivalence or host compatibility.
The SDK inventory, relative documentation links, repository study hashes
and version checks passed. The Go module retains its v2 import path.

## RC20 private candidate

| Check | Local result |
| --- | --- |
| JVM tests | 252 passed on JDK 17 in Asia/Tokyo and 252 on JDK 21 in UTC, no errors or skips. Used separate Gradle user homes after initial lock contention. |
| Public API | 245 top-level declarations match the baseline. All 3,554 RC12 public declarations and members were retained, with two additions. |
| Regression and replay | Seven reference JARs, five CSVs, forecast and adaptive controls, 450 simulation observations and 78 paired months passed. |
| SDKs | Kotlin and Java consumers, installed engine, four engine bridges, Python wheel, TypeScript package, .NET package, offline Go v2 consumer, vet and three race-enabled Go runs passed. |
| Integration | Storage, Lettuce, cluster reassignment, PostgreSQL restart and multi-JVM admission checks passed. The synthetic scheduling check assigned four million items across seven sources and eleven zones. |
| Tooling | Spotless and Detekt passed. The kit verifier rejected incorrect digest, inventory, content, visibility and version controls. |

The RC13 continuous trial is a different build. It is not evidence of a
completed RC20 day. A full trial needs a stable host that outlives the
entire run and a complete validated log. A pass for a short replay or
a simulated day cannot substitute for this.

Remaining external checks include a full upstream history scan, hosted
JDK matrix, container execution, Kubernetes scheduling and a separate TCP
Jupyter kernel. The five cells passed in-process. The host denied network
interface enumeration in ZeroMQ. Keep the Boot 3 findings open and use
the [dependency review](../SECURITY.md). No release approval is implied.

## RC21

The RC20 checkout was reconstructed from the private branch. Its source
archive matched the previous SHA-256
`4662289eae72e6c00c8beba73ba2480a9e0eb7a65c92beb4c53de452974fceb2`.
The prior day-trial log was absent after the environment restart. Its
completion cannot be established from this checkout.

The default demo selected Boot 4.0.10 and the compatibility flag selected
Boot 3.5.16. Both passed management disabled/enabled, Redis degradation,
PostgreSQL failure, recovery and refresh checks. Gradle rejected a second
starter on compile and runtime classpaths in either order. The independent
[host check](spring.md) covers ordinary library directories and packaged
Boot applications. Maven users must run that check separately.

The pinned [Spring review](../SECURITY.md) still records six artifact
matches across five advisories on 61 Boot 3 demo coordinates. Boot 4
had zero explicit matches on 75 coordinates. No version match is waived.
The checks describe the synthetic application only.

[Delayed selection](../validation/README.md) did not improve pooled
useful preparations. All existing prediction defaults remain unchanged.

JDK 17 and JDK 21 passed 252 tests each without skips. The 245 top-level
JVM declarations matched the baseline. Kotlin and Java consumers, Go v2
with the race detector, ASP.NET Core, NestJS, eleven TypeScript tests,
fifteen Python tests and five in-process notebook cells passed locally.
These checks do not replace the hosted matrix or deployment tests.

## RC22

JDK 17 (Asia/Tokyo) and JDK 21 (UTC) passed 255 tests each, with no skips.
Both snapshots agree on 245 top-level JVM declarations. The comparison with
RC21 retained all 3,556 declarations and members. The additions are
`suggestedCenter` and a Kotlin compiler-generated accessor. Spotless and
Detekt passed. The installed prediction engine and its Python, Go v2, .NET
and TypeScript bridges passed, as did the Go race test.

The [paired replay](../validation/README.md) covers 84 months at 20 input
orderings. A repeat with the compatibility-preserving implementation produced
byte-identical aggregate tables. Timing remains opt-in. No candidate selection
or budget changed.

The local history scan covers only reconstructed objects. Verify now includes
the private development branch so a hosted checkout can scan full history
and run Compose and TCP Jupyter. Local notebook execution covered five cells
in process. A hosted pass, Kubernetes deployment and a validated 24-hour
trial require separate evidence. Keep the Boot 3 review open.

## RC23 through RC28

The [trial analyzer](../study/README.md#rc23-trial-analysis) verified two
Linux smoke trials with 9,000 reads each. It classified an interrupted
55,500-read trial as incomplete. These were RC22 fixtures. No Mac or full
day result is inferred.

RC28 passed 261 JVM tests on each of JDK 17 and JDK 21 without skips.
The API snapshots match across 15 modules. The member comparison retained
all 3,558 RC22 entries. Kotlin formatting and static diagnostics passed.
The local checks included the Go race test, the .NET and TypeScript
examples, 15 Python tests and five in-process notebook cells.

See [the evaluation](../validation/README.md#rc28-independent-results)
for 102 months of comparisons across 17 slices and 20 orderings, including
the separate exploratory period. The timing and cost changes are opt-in.
Previous open infrastructure and Boot 3 reviews remain separate.

## RC29 and RC30

RC29 added matched tail measurements. In one 9,000-read Linux smoke run
under concurrent builds, all reads completed without source calls, timeouts
or errors. Across the slowest 1% of each interval, mean scheduled latency
was 117.231 ms. Dispatch contributed 27.74%, worker queueing 18.46% and
the HTTP round trip 53.80%. This includes client and loopback overhead.
Attribution cannot be reconstructed for the older RC28 outlier.

RC30 checked both Spring lines, rejected mixed starter classpaths and
exercised outage, refresh and recovery. Lettuce passed on Reactor 3.8.9.
See the [resolved inventory review](../SECURITY.md) for the six advisories known at RC30.

## RC31 readiness

**Hold for private evaluation.** RC31 passed 261 tests without skips on each
of JDK 17 and 21. Comparison with RC28 preserved 3,572 public JVM declarations
and members. Both Spring examples ran, and the storage, cluster and Lettuce
recovery checks passed. The validation scripts replay the existing forecasting
policies. No prediction defaults or training data changed in RC29 through RC31.

The [Apple Silicon launcher](macos.md) archives the checked-out RC31 commit.
For a day run, use the analyzer with `--require-day`. It checks 720 cycles,
at least 86,400 seconds elapsed, the validated CSV digest, paired measurements
and matching installed JAR and harness hashes. It rejects a short smoke run
or an older log without this evidence. These checks assume a trusted host.

Still required before reconsidering distribution:

- Record a full matching day run. Do not combine interrupted trials.
- Complete hosted verification on both JDKs and scan the full intended Git history.
- Exercise a live Compose deployment and a live Kubernetes cluster. Local
  Compose validation and Helm rendering only check configuration.
- Run the tutorial with a separate Jupyter kernel over TCP.
- Resolve the Spring advisories before distribution. Boot 3 remains
  an explicit experimental option for existing hosts in private evaluation.
  Boot 4 remains the default.

## RC32 audit

Rebuild the source archive after any same-version change. Staging now compares
it byte for byte with a fresh archive from the clean index. This catches a
stale source ZIP even when the earlier checksums still agree. Continue to
rebuild binary artifacts independently with verify_candidate.py.

For a full history review, obtain a fresh mirror and capture
`git ls-remote --heads --tags --refs origin` into a trusted file outside it.
From the mirror run the trusted checkout's history_audit.py with
`--refs /absolute/path/to/snapshot`. A shallow clone, empty snapshot or
different set of branches and tags must fail. This checks advertised refs
at snapshot time, not hidden or deleted refs.

Hosted run 51451173520 recorded zero steps on both JDK jobs. No job log was
available to establish the cause. Both TCP and IPC kernel startups failed
with OS permission errors in the Linux lab. Keep those checks open.

## RC37 readiness

Private evaluation only. Keep Boot 4 as the default and require explicit
selection of the experimental Boot 3 demo. Keep Go on its existing /v2
module path. The SDK uses the RC34 rolling calculation. The unsuccessful
RC35 history gate lives only in [replay validation](../validation/README.md#rc36-history-selection).
See the [Kotlin controls and timing experiment](../study/README.md#rc33-clock-control).

The refreshed RC31 kit includes the Boot 3 decision. It cannot establish
RC37 readiness. In a clean checkout, run the private workflow checks and
rebuild the kit for the current revision. Use the [Apple Silicon launcher](macos.md)
in a separate clone after any older trial finishes. Keep the original logs.

The outstanding checks are a continuous matching 24-hour trial, hosted
JDK 17 and 21 verification, a final history refresh, real Compose and Kubernetes
deployments, the separate TCP notebook kernel and resolution of the [seven Boot 3 advisories](../SECURITY.md#rc37-spring-review). The old Kotlin count discrepancy remains unexplained.
No local smoke test replaces these checks.

## RC37-A review

The 2026-12-23 GitHub API snapshot through 0c0a993 covered 59 branches,
21 pull-request refs and no tags. Its 153 commits referenced 132 distinct
root trees and 3,660 unique file contents. All file object IDs were checked.
The project's signature scan found no matches in those files or messages.
One address outside GitHub noreply appeared in 116 commits. Keep the original
history private pending a disclosure decision. Recheck later commits and
the intended refs before distribution. A local clone cannot attest remote coverage.

The RC37 build at 62c72d3 added seven Spring review checks. The private kit
passed 69 payload checks and 61 files matched on rebuild. The checks below
must be repeated after changes. Boot 3 is experimental and still on hold.

Hosted run 51467371640 failed with no steps on either JDK. Each job reported
one annotation whose text was unavailable through the connector. The cause
remains unconfirmed. Check the annotations in the Actions UI before retrying.
Run `bash scripts/local-ci.sh --source` on a trusted checkout for the shared
source tests. For the local JVM matrix set JAVA_HOME_17_X64 and JAVA_HOME_21_X64
to the corresponding JDK homes and run `bash scripts/local-ci.sh --jvm`.
Set OFFLINE=yes only with populated Gradle caches. These commands test committed
HEAD in disposable clones. The JVM mode and GitHub Actions use the Boot 4 demo
on both JDKs. They exclude the experimental Boot 3 module from Gradle,
API comparison and binary packaging. Use CACHEONCUE_BOOT4_ONLY=1 to reproduce
the 14-module profile locally, including private kit verification. Source
archives retain shared code and manual compatibility checks. Gradle writes
to the clone's local repository. This subset excludes hosted CI, external SDK
builds and live service checks.

## RC38 readiness

RC38 adds [paired replay checks](../validation/README.md#rc38-personal-timing-and-ordering).
Keep both trials outside the SDK. Use the [RC38 Mac procedure](macos.md)
in a separate checkout after any earlier trial finishes. Evidence from
RC37 does not establish a continuous RC38 run. Keep the hosted JDK matrix,
live Compose and Kubernetes checks, independent notebook kernel and
[Boot 3 hold](../SECURITY.md#rc37-spring-review) open until verified.
Keep the Git history private and refresh the target refs before any release.

## RC44 readiness

The [forecast audit](../validation/README.md#rc44-forecast-audit) retains
the RC38 runtime. Use the [Mac procedure](macos.md) in a separate clone
after an older run finishes. Require evidence tied to the exact revision.
A short Linux recovery test cannot establish 24-hour Apple Silicon behavior.

Keep hosted verification, live Compose and Kubernetes, a separate notebook
kernel and the [Boot 3 hold](../SECURITY.md#rc37-spring-review) open.
Keep the original Git history private. Review current refs and metadata
before any distribution decision. No tag or external package is required.

## RC50 readiness

The [RC50 comparison](../validation/README.md#rc50-forecast-audit) keeps
all experiments outside the SDK. The extra evidence checks reconstruct
each decision using only closed months from the same segment and panel.
Run the [Mac trial](macos.md) on this exact revision in a fresh checkout
once earlier trials finish. Keep their reports separate. Confirm 720 cycles
and a full day before counting the trial. Keep hosted jobs, live Compose
and Kubernetes, the independent notebook kernel, the Boot 3 advisory hold
and the final private history review open. Do not distribute this build.

## RC56 readiness

Run the [budget checks](../validation/budget-results.md) and the
[Mac procedure](macos.md) at the matching revision. Preserve any active
earlier trial and its reports. A Linux build cannot certify an Apple
Silicon run. The hosted matrix, live Compose and Kubernetes, independent
notebook kernel, [Boot 3 hold](../SECURITY.md#rc37-spring-review) and
pre-distribution history review require separate evidence.

## RC62 readiness

The [transfer audit](../validation/transfer-results.md) qualifies two
rules for further opt-in trials. Neither changes SDK behavior. Start with
the stable rule in shadow mode to measure cohort losses before deployment.
Keep the [RC56 open checks](#rc56-readiness) in force. Retain Go /v2.
No trial receipt is implied by a source check or private package build.

## RC68 readiness

See [paired windows](paired-windows.md) for new JVM declarations, replay
evidence and performance. Use the [RC63 protocol](../validation/rc63-protocol.md)
and preserve the [open checks](#rc56-readiness). Evaluate in shadow mode
before applying dates. A private candidate does not establish host readiness.

## RC74 readiness

The [shadow evaluation](window-shadow.md) found a repeatable loss on
departures. Keep the baseline for serving. The [prior checks](#rc68-readiness)
still apply. An allocation that fits a daily window limit may still exceed
an instantaneous loader or memory limit.

## RC80 readiness

The [risk comparison](risk-shadow.md) missed its adoption threshold.
Keep baseline scheduling and continue the [RC74 checks](#rc74-readiness).
Neither the positive Houston result nor a zero change after abstention
is sufficient to enable transfers by default.

## RC86 readiness

The [strategy comparison](strategy-shadow.md) missed the reserved-panel
criterion in Denver and on Stack Overflow. Leave scheduling unchanged.
The [prior readiness checks](#rc80-readiness) remain in force.

## RC92 readiness

The table distinguishes the GitHub runner from the Mac and its emulated containers. Results apply to the revisions shown. They do not certify production readiness.

| Revision | Environment | Evidence |
|---|---|---|
| [fb3e680](https://github.com/balus13/CacheOnCue/commit/fb3e680c51b32232de96a645d2a19fb67d8e9e39) | GitHub Actions on main | [Verify](https://github.com/balus13/CacheOnCue/actions/runs/52214744640) passed on JDK 17 and 21. JDK 21 covered the installed Python SDK, Jupyter, JVM bridge, formatting, source rebuild, Spring recovery and Compose. |
| b5b6a0e | Pull request | [Both jobs passed](https://github.com/balus13/CacheOnCue/actions/runs/52212428782) before [PR #1](https://github.com/balus13/CacheOnCue/pull/1) merged. Only the SDK baseline changed. |
| e28ba61 | Mac, Linux ARM64 containers | Boot 4 and Compose passed. Single-node Minikube with Calico passed Helm install, network isolation, pod replacement, Prometheus queries and rules, datastore recovery and rollback. |
| [dd440c0](https://github.com/balus13/CacheOnCue/commit/dd440c0a99bea43ffcfbaade5c02f19ed198c8ad) | Mac, December 26 | The local matrix failed overall. Native macOS and Linux ARM64 passed Jupyter. The emulated Linux AMD64 kernel timed out on Apple Silicon. The hosted result above covers a different environment. |

Run the [history and dependency checks](../SECURITY.md#stable-verification-scope) on the exact candidate. The [optional trainer](../SECURITY.md#rc92-training-recheck) remains outside the supported runtime.

### Earlier endurance run

On `87a6741`, 720 cycles completed in 24.13 hours. Across 8,640 intervals there were 6,480,000 reads at 75.10 requests/s with no errors, timeouts or origin calls. The highest interval P99 was 160.347 ms. This is a synthetic storage test on an earlier revision. It does not measure [monthly snapshot availability](snapshot-study.md).

The baseline scheduler remains enabled. The [Go module](../go/go.mod) retains its v2 path. See [verification procedures](#rc56-readiness), [Spring scope](../SECURITY.md) and [migration results](migration-v3.md).
