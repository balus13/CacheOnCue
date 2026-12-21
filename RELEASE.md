# CacheOnCue v1.0.0-RC1

RC1 keeps the runtime and schema of v0.16.0 unchanged. The [candidate guide](docs/rc1.md) covers local installation, API scope, migration and reproducible builds. No public tag or external package accompanies this review.

See the [v0.16 stabilization results](docs/traffic.md) for dispatch budgets, opt-in revision reuse, recovery and deployment limits.

The [v0.15 readiness review](docs/readiness.md) covers the private development build and its remaining release gates. The [measurements](verification/readiness/report.md) use synthetic inputs.

Development only. The private v0.1.0 draft stays on its previous revision. No artifacts have been released to a registry. See the [module guide](docs/framework.md) for the new API. The experiments below cover the retained reference implementation.

CacheOnCue is a Kotlin/JVM framework for preparing account snapshots before a likely visit. Start with the [forecast example](README.md#run-a-forecast), then compare the cost of a second fetch with the risk of displaying the wrong version.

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
(cd build && sha256sum -c CacheOnCue-1.0.0-RC1-source.zip.sha256)
```

The digest identifies this specific ZIP. GitHub's automatic source downloads use different archive metadata. To compare them, compare the extracted files.
