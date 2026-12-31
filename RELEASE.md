# CacheOnCue v3.0.1 (in preparation)

This patch retains the latest successful check when two reads of the same
invoice revision finish out of order. It restores JDBC connection state
before returning connections to the pool and corrects background failure
counters in Python and TypeScript. See the [changelog](CHANGELOG.md) for
the regression checks, demo image and all changes since 3.0.0.

The source tree targets 3.0.1. Registry examples below still refer to the
published 3.0.0 packages. The Go SDK stays at v2.29.0 with its own tag.

## Published baseline v3.0.0

[Upgrade from 2.20.0](docs/migration-v3.md) · [Technical white paper](docs/white-paper.md) · [Verification by commit](docs/verification.md#stable-300)

[CacheOnCue 3.0.0](https://github.com/balus13/CacheOnCue/releases/tag/v3.0.0) is the stable release from [commit 2cdd682](https://github.com/balus13/CacheOnCue/commit/2cdd682e341f17d530b14a586cbbac057d396dad). [Install the published packages](docs/quickstart.md#install-from-a-registry) or download the source archive and checksum from the release page.

See the [changes since RC92](CHANGELOG.md), [build rehearsal](docs/sdk-preview.md#release-rehearsal) and [upgrade checklist](docs/migration-v3.md#before-switching-traffic).

## Evaluation results

In a simulation of 12 million accounts, **98.32% of first monthly opens**
had a saved snapshot available within one second under the study assumptions.
Check the [freshness measurements](docs/snapshot-study.md#how-to-read-the-results)
before using historical values. Confirm a current balance before payment.

The separate 24.13-hour Mac trial at `87a6741` completed 6,480,000 reads
with no errors or timeouts. This synthetic trial does not measure the
monthly availability rate. See [results by commit](docs/verification.md#rc92-readiness).

## Scope and compatibility

Use JDK 17 or 21. The only Spring starter targets Boot 4. The baseline scheduler works without a trained model. Keep the [optional trainer](SECURITY.md#rc92-training-recheck) out of application environments. See the [quick start](docs/quickstart.md) and [changes](CHANGELOG.md).

The Go module has its own version in [go/VERSION](go/VERSION). Retain
`github.com/balus13/CacheOnCue/go/v2` and [install the tagged module](docs/go.md#install).
For Python, the normalized wheel version is `3.0.0`. No registry tag is required.

Only consumers coming from v1 need the [2.0 migration checklist](docs/v2.md).

| Application | Dependency | Entry point |
| --- | --- | --- |
| Kotlin | `io.github.balus13.cacheoncue:cacheoncue-core:3.0.0` | `io.github.balus13.cacheoncue.CacheOnCue.create` |
| Java | `io.github.balus13.cacheoncue:cacheoncue-java:3.0.0` | `io.github.balus13.cacheoncue.jdk.CacheOnCue.builder` |
| Python | PyPI `cacheoncue==3.0.0` | `cacheoncue.AsyncCache`, `cacheoncue.PredictionClient` |
| Go | Go SDK 2.29.0 in `go/` | `cacheoncue.New`, `cacheoncue.NewClient` |
| TypeScript | npm `cacheoncue@3.0.0` | `AsyncCache`, `PredictionClient` |
| C# | NuGet package `CacheOnCue` 3.0.0 | `AsyncCache<T>`, `PredictionClient` |

## Evaluation limits

Historical balances can be stale. Show the verification time and check the source before payment. Measure whole screens separately when several sources must respond. Existing JVM consumers should review the [binary upgrade trial](docs/migration-v3.md#binary-migration-trial-december-25).

## Distribution and limits

CacheOnCue ships as source and packages under [Apache 2.0](LICENSE). It targets JVM 17 bytecode and is tested on Java 17 and 21. The source package includes the Gradle wrapper. Reference build dependencies and test servers are downloaded separately with pinned checksums. See [third-party components](THIRD_PARTY.md).

Use synthetic data only. The example adapters do not provide production access control. Each caller must enforce shared source budgets across batches. The experiments do not establish live latency, production adoption or historical deployment. See [security reporting](SECURITY.md) and [rollback guidance](ROLLBACK.md).

## Reproducible reference JARs

Kotlin can write different ZIP timestamp fields for identical classes in different time zones. The packaging step sorts entries with the manifest first, fixes timestamps and permissions, and stores each entry without compression. This increases archive size. All seven JARs include LICENSE and NOTICE. The verification scripts compare the packaged bytes against the SHA-256 files in verification/.

When updating reference hashes, compare the unpacked entries and run the suite in two time zones. Investigate any changes to class files before accepting new hashes.

## Rebuild the source archive

From a clean checkout of the `v3.0.0` tag, run the following commands with Python 3.12 and Git. The script packages the Git index, including the tests, reference data and documentation. It excludes untracked downloads and build outputs.

```bash
python3 scripts/package_source.py
(cd build && sha256sum -c CacheOnCue-3.0.0-source.zip.sha256)
```

The digest identifies this specific ZIP. GitHub's automatic source downloads use different archive metadata. To compare them, compare the extracted files.
