# Evaluate CacheOnCue 1.0.0-RC1

This is a private candidate for synthetic evaluation. Use a full JDK 17 or 21 with javac and javap. The build uses Gradle 8.12.1, Kotlin 2.1.21 and JVM 17 bytecode. The Gradle publication destination is the local build/repository directory. No external repository credentials are needed.

This document records RC1 only. Use the [current candidate guide](candidates.md) for later versions.

## First run

From the checkout root, run the commands below. After extracting the packaged ZIP on Linux, restore the wrapper permission with `chmod +x gradlew` if needed.

```sh
./gradlew clean test publish
./gradlew -p examples/consumer clean run
python3 scripts/check_jvm_api.py
```

The [inventory application](../examples/consumer/src/main/kotlin/Inventory.kt) makes three reads and two source requests. It reads the same item twice, changes the source, invalidates that key and checks the next result. All dependencies on CacheOnCue resolve from local Maven metadata. If resolution fails, check the version in VERSION and rerun the first command in the checkout root.

For another Gradle Kotlin project, replace the path below with the absolute path of the generated repository. Restrict resolution of the CacheOnCue group to that directory.

```kotlin
repositories {
    exclusiveContent {
        forRepository { maven { url = uri("/absolute/path/to/CacheOnCue/build/repository") } }
        filter { includeGroup("io.github.balus13.cacheoncue") }
    }
    mavenCentral()
}
dependencies {
    implementation("io.github.balus13.cacheoncue:cacheoncue-core:1.0.0-RC1")
}
```

## Upgrade from 0.16.0-SNAPSHOT

1. Keep a copy of the previous configuration and local artifacts. Stop new preparation jobs and drain outstanding claims before changing workers.
2. Update every CacheOnCue module to 1.0.0-RC1 together. Remove snapshot overrides. Recompile the host with its existing Kotlin settings. RC1 changes coordinates and verification tooling only. It introduces no database migration, key format change or new runtime default.
3. Run the inventory consumer, then your own isolated tests for a miss, a hit, invalidation, concurrent refresh and an unavailable store. Confirm that raw account keys never appear in metrics or logs.
4. Start with demand-only reads and strict revision checks. Compare first-read freshness, stale repeat reads, blocking calls and total calls on the same trace before enabling preparation. Resume one source at a time. Follow the [rollback procedure](../ROLLBACK.md) on a regression. Never replay an obsolete preparation after a payment.

## Architecture and support boundary

| Component | Candidate behavior | Host responsibility |
|---|---|---|
| [Core](framework.md) | One cache instance coordinates in-flight loads. | Scope keys by tenant and authorization, bound work and close instances. |
| [Planning](traffic.md) | A local dispatch budget limits speculative calls within one process. | Supply complete evidence, cap demand traffic separately and coordinate quotas across replicas. |
| [Storage](storage.md) | Strict reads check PostgreSQL metadata. Redis can lose hot copies. | Keep revision reuse at zero when late invalidation is unacceptable. Isolate Redis traffic and budget for per-operation connections. |
| [Distributed replay](distributed.md) | The writer barrier waits for complete feeds. | Reconcile lost writers, retain audit evidence and retire expired observations. |
| [Spring](spring.md) | Management is disabled by default. | Enforce authentication, authorization and transport controls outside the demo. |

The supported evaluation surface is the documented Kotlin/JVM module API. The historical example namespace, research code, test fixtures and demonstrations are outside the compatibility commitment. The [JVM baseline](../verification/jvm-api.txt) checks public top-level JVM declarations. It cannot establish source compatibility for every Kotlin caller, behavioral equivalence or compatibility with every third-party dependency. Review any change to the baseline before accepting it.

## Rebuild and verify

Use a clean Git checkout on Linux with Python 3.12 and Git. Run the first-run commands above to populate dependency caches. Then run the following commands with the same JDK and time zone.

```sh
python3 scripts/package_source.py
python3 scripts/verify_candidate.py
```

The [candidate check](../scripts/verify_candidate.py) repackages HEAD in a separate checkout, compares the source ZIP, extracts that ZIP and rebuilds all modules offline with the Gradle build cache disabled. It compares each main JAR, sources JAR, Maven POM and Gradle module descriptor. It verifies embedded licenses, checks the API and runs the inventory application against rebuilt dependencies. The local build/candidate.sha256 lists 45 content digests by filename. The check compares builds within one environment and makes no cross-JDK byte-identity claim.

## Evidence limits

The [population replay](readiness.md) models four million keys in batches. The [HTTP experiment](traffic.md) exercises one warm key and deliberate Redis downtime. Neither result establishes production capacity. High-cardinality traffic, long-running memory growth, regional failover and live data governance require deployment-specific testing. No external deployment or historical adoption is inferred from these fixtures.
