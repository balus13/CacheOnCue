# CacheOnCue v3.0.0-RC92

[Upgrade from 2.20.0](docs/migration-v3.md) · [Technical white paper](docs/white-paper.md) · [Verification and open checks](docs/verification.md)

**Private evaluation only. Distribution is on hold.** There is no published 3.0.0 package from this build.

## Evaluation results

In a simulation of 12 million accounts, **98.32% of first monthly opens**
had a saved snapshot available within one second under the study assumptions.
Check the [freshness measurements](docs/snapshot-study.md#how-to-read-the-results)
before using historical values. Confirm a current balance before payment.

The separate 24.13-hour Mac trial at `87a6741` completed 6,480,000 reads
with no errors or timeouts. This synthetic trial does not measure the
monthly availability rate. See [results by commit](docs/verification.md#rc92-readiness).

## Scope and compatibility

The [release review](docs/release-review.md) records reproducible local checks and remaining blockers. The [snapshot study](docs/snapshot-study.md) and [whole-screen comparison](study/invoice/screens.md) cover different workloads. The prediction and retention defaults are unchanged.

See the [Apple Silicon trial](docs/macos.md)
and [remaining checks](docs/verification.md#rc92-readiness).
See the [strategy comparison](docs/strategy-shadow.md). Scheduling defaults are unchanged. Leave optional historical diagnostics off outside private evaluations.

Verify only [Spring Boot 4](docs/spring.md) for RC92. Set
`CACHEONCUE_BOOT4_ONLY=1` before running manual builds. The private JVM
kit excludes Boot 3 binaries. The [compatibility sources](SECURITY.md#rc92-verification-scope)
remain experimental and are outside the supported matrix.

See the [RC36 paired evaluation](validation/README.md#rc36-history-selection)
for the experimental JVM policies. Existing scheduling defaults remain in force.

The [history planner](docs/probability-prefetch.md) remains opt-in.
Recent weighting and radius suggestions are experimental. Review the
[paired results](validation/README.md) before changing load budgets.
The SDKs preserve their existing defaults. Background refresh checks
the durable revision before invoking the loader. Conditional writes
remain necessary when another writer commits during the load.

See the [uninterrupted recovery procedure](study/README.md) and the
[monitoring check](deploy/README.md). Completion of a private build does
not approve public distribution.

The Go module has its own version in [go/VERSION](go/VERSION). Retain
`github.com/balus13/CacheOnCue/go/v2` and the [local replacement](docs/go.md).
For Python, the normalized wheel version is `3.0.0rc92`. No registry tag is required.

Only consumers coming from v1 need the [2.0 migration checklist](docs/v2.md). Registry publication remains disabled.

Private build for Kotlin, Java, Python, Go, TypeScript and C#. The [.NET 10 SDK](docs/dotnet.md) includes an ASP.NET Core example. The [TypeScript SDK](docs/typescript.md) includes a separate NestJS example. The [Go SDK](docs/go.md) adds generic local snapshots and HTTP planning. The [Python SDK](docs/python.md) adds an asyncio cache, HTTP planning and admission, a FastAPI example and an executable Jupyter notebook. Kotlin and Java share the JVM runtime. Python keeps local snapshots in its own process. No packages have been published.

| Application | Dependency | Entry point |
| --- | --- | --- |
| Kotlin | `io.github.balus13.cacheoncue:cacheoncue-core:3.0.0-RC92` | `io.github.balus13.cacheoncue.CacheOnCue.create` |
| Java | `io.github.balus13.cacheoncue:cacheoncue-java:3.0.0-RC92` | `io.github.balus13.cacheoncue.jdk.CacheOnCue.builder` |
| Python | Local cacheoncue 3.0.0rc92 wheel | `cacheoncue.AsyncCache`, `cacheoncue.PredictionClient` |
| Go | Go SDK 2.29.0 in `go/` | `cacheoncue.New`, `cacheoncue.NewClient` |
| TypeScript | Local ESM package in `typescript/` | `AsyncCache`, `PredictionClient` |
| C# | Local NuGet package `CacheOnCue` 3.0.0-RC92 | `AsyncCache<T>`, `PredictionClient` |

Build JVM modules with a full JDK 17 or 21. The Gradle publish task writes only to build/repository inside this checkout.

```sh
./gradlew clean test publish
./gradlew -p examples/consumer clean run
./gradlew -p examples/java clean run conformance
python3 conformance/reference.py
```

See the [upgrade guide](docs/candidates.md), [runtime modules](docs/framework.md) and [interoperability scope](conformance/README.md). The [Python verification script](scripts/verify_python.sh) exercises the installed wheel and engine in an isolated environment with Python 3.11+ and the build package. Run the engine on loopback with synthetic data. Quota state is process-local and must be reconciled after restart.

See the [v0.16 stabilization results](docs/traffic.md) for dispatch budgets, opt-in revision reuse, recovery and deployment limits.

The [v0.15 readiness review](docs/readiness.md) covers the private development build and its remaining release gates. The [measurements](verification/readiness/report.md) use synthetic inputs.

## Reference experiments

CacheOnCue is a Kotlin and Java framework for preparing account snapshots before a likely visit. Start with the [forecast example](README.md#run-a-forecast), then compare the cost of a second fetch with the risk of displaying the wrong version.

See the [v0.3 planning guide](docs/prediction.md) for the separate synthetic monthly replay and its limitations.

See the [adaptive comparison](docs/adaptive.md) for v0.4 and its assumptions.

See the [scheduler guide](docs/scheduler.md) for v0.5 execution and recovery semantics.

See the [storage guide](docs/storage.md) for the v0.6 adapters and server verification.

See the [cluster guide](docs/cluster.md) for the v0.7 worker protocol and its limits.

See the [observability guide](docs/observability.md) for the v0.8 metrics and replay methodology.

See the [v0.9 prefetch guide](docs/prefetch.md) for source policy selection, holdout results and limitations.

See [guarded preparation](docs/guarded.md) for v0.10 profile selection, durable history and compatibility checks.

See the [paired replay guide](docs/replay.md) for the v0.11 closed-month simulation and its assumptions.

See [automatic selection](docs/automatic.md) for the v0.12 journal, monthly rollback rules and deployment limits.

See [distributed replay](docs/distributed.md) for the v0.13 PostgreSQL journal, worker protocol and scale fixture.

See the [Spring Boot integration](docs/spring.md) for the v0.14 starter, private demo and recovery checks.

## What to evaluate

- Predict a visit date, schedule early and late work, and apply source limits.
- Exercise cache eviction, invalidation and restart behavior with [two local processes](integration/README.md).
- Repeat the [synthetic experiments](docs/reproduction.md). Under stable demand the historical filter kept the mean wrong-version rate at 0.21%. Under drift it rose to 3.82%. A historical threshold cannot guarantee future freshness.

## Distribution and limits

This evaluation version ships as source under [Apache 2.0](LICENSE). It targets JVM 17 bytecode and is tested on Java 17 and 21. The source package includes the Gradle wrapper. Reference build dependencies and test servers are downloaded separately with pinned checksums. See [third-party components](THIRD_PARTY.md).

Use synthetic data only. The example adapters do not provide production access control. Each caller must enforce shared source budgets across batches. The experiments do not establish live latency, production adoption or historical deployment. See [security reporting](SECURITY.md) and [rollback guidance](ROLLBACK.md).

## Reproducible reference JARs

Kotlin can write different ZIP timestamp fields for identical classes in different time zones. The packaging step sorts entries with the manifest first, fixes timestamps and permissions, and stores each entry without compression. This increases archive size. All seven JARs include LICENSE and NOTICE. The verification scripts compare the packaged bytes against the SHA-256 files in verification/.

When updating reference hashes, compare the unpacked entries and run the suite in two time zones. Investigate any changes to class files before accepting new hashes.

## Rebuild the source archive

From a clean Git checkout of the reviewed revision, run the following commands with Python 3.12 and Git. The script packages the Git index, including the tests, reference data and documentation. It excludes untracked downloads and build outputs.

```bash
python3 scripts/package_source.py
(cd build && sha256sum -c CacheOnCue-3.0.0-RC92-source.zip.sha256)
```

The digest identifies this specific ZIP. GitHub's automatic source downloads use different archive metadata. To compare them, compare the extracted files.

## Private kit

The JDK 21 verification job runs scripts/stage_private.py after source reconstruction and a fresh inventory. Look for PRIVATE_KIT in the job log. To retain a local copy, run the same workflow steps in a private checkout. The file build/CacheOnCue-3.0.0-RC92-private.zip contains a relative Maven repository, wheel, NuGet and npm packages, source ZIP including Go and documentation, offline audit inventory, site preview and manifest.json. Check the whole-file digest against your own trusted build log. The manifest is unsigned. No binary is uploaded or retained by the workflow.

Use the [quickstart](docs/quickstart.md) after extracting the source ZIP. Open site/index.html locally. Before any future external release, review [privacy and audit limits](SECURITY.md), package ownership, credentials, provenance and signing separately. The public privacy check is intentionally independent of private verification.

## Local Verify matrix

Use two clean disposable Linux clones of the same trusted commit. Install PyYAML 6,
JDK 17 and 21, Python 3.11+, Node 22+, Go, .NET 10 and Docker Compose.
Set JAVA_HOME to the matching JDK in each clone. Run
`python3 scripts/local_verify.py 17` in one and
`python3 scripts/local_verify.py 21` in the other. Add --list to preview steps.
The runner executes the push steps from Verify with Bash and stops on error.
It needs network access for uncached dependencies. Keep the logs locally.
Successful local checks do not change GitHub status or override branch protections.

## Verifying the local kit

Use a trusted checkout of the same version. Copy the SHA-256 value from
your own PRIVATE_KIT build log and set TRUSTED_SHA256 to that value.
Run the following command before extracting the kit.

```bash
python3 scripts/verify_private_kit.py "build/CacheOnCue-$(cat VERSION)-private.zip" "$TRUSTED_SHA256"
```

The checker reads the whole-file digest first. It then verifies the version,
private marker, exact member list, unique manifest keys and the digest of
each of the 69 payloads. A digest taken only from the downloaded file does
not authenticate the build. The kit has no publisher signature.
