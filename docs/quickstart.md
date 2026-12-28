# Run one SDK from source

Start in the repository root on Linux. Use synthetic inventory and a single authorization scope. The local examples do not need a running Prediction Engine. Build tools may download dependencies. The Gradle publish task writes only to build/repository.

Use JDK 17 or 21 for the JVM examples. Spring applications use the Boot 4 starter.
No Spring profile is required for the standalone Java and Kotlin examples.

| Client | Requirements | Command | What to verify |
|---|---|---|---|
| [Kotlin](framework.md) | JDK 17 or 21 | `bash gradlew publishAllPublicationsToMavenRepository && bash gradlew -p examples/consumer run forecast` | Inventory and a monthly plan |
| [Java](framework.md) | JDK 17 or 21 | `bash gradlew publishAllPublicationsToMavenRepository && bash gradlew -p examples/java run conformance` | Blocking reads and shared trace |
| [Python](python.md) | Python 3.11+ | `PYTHONPATH=python/src python3 examples/local_read.py` | Two reads and one source call |
| [Go](go.md) | Go 1.22+, GNU sed | `bash scripts/go_consumer.sh` | Offline consumer PASS with /go/v2 |
| [TypeScript](typescript.md) | Node 22+, npm | `bash scripts/verify_typescript.sh` | SDK tests, npm archive and NestJS HTTP |
| [C#](dotnet.md) | .NET 10 SDK, unzip | `bash scripts/verify_dotnet.sh` | Checked NuGet payload and ASP.NET Core |

## Choose a read policy

1. Authorize the request. Partition the key by tenant, subject, permission revision and data version.
2. Use bounded capacity and loader concurrency. Set the maximum age from the business freshness requirement. Start without background refresh.
3. Read twice inside the freshness interval. Confirm one successful source call. Invalidate after a write and confirm the next read observes the update. Close owned cache resources during shutdown.
4. For preparation, first evaluate against a demand-only baseline. Read [behavior differences](parity.md), [engine transport](engine.md), [source budgets](adaptive.md) and [migration from 2.20.0](migration-v3.md).

## Opt-in JVM forecast

Add the cacheoncue-prediction artifact at the checkout version. Java 17 example with java.time.LocalDate, java.util.List and io.github.balus13.cacheoncue.prediction.Cadence imported.

```java
var first = LocalDate.of(2026, 1, 1);
var forecast = Cadence.predict(first.plusDays(21),
    List.of(first, first.plusWeeks(1), first.plusWeeks(2)));
forecast.ifPresent(c -> System.out.println(c.model + " " + c.date));
```

Expected output is `weekly 2026-01-22`. Use only events known at the cutoff. Group by one account and calendar zone. The function deduplicates dates, ignores cutoff and later days, and uses up to 13 prior dates. With fewer than three dates it abstains. Recompute after observing new outcomes.

Monthly, weekly, fortnightly, two-month and four-week candidates compete on one-step errors capped at 30 days. Ties follow that order. At least half the gaps must be within three days and mean capped error cannot exceed six days. A past prediction expires. The window radius uses the 75th percentile of errors clamped to one through seven days. Confidence is (three-day hits + 1) / (gaps + 2), an in-sample score with no probability calibration. This helper neither schedules loads nor changes the v1 protocol.

## Diagnose a failed setup

- Missing local JVM artifacts usually mean the consumer was started before the root build completed. Run both commands from the same checkout.
- A Go import error often indicates mixed v1 and v2 module paths. Use the [local replace instructions](go.md).
- For a failed Python import, check the working directory and use the [wheel installation steps](python.md) outside the checkout.
- If an engine call fails, preserve authorized ordinary reads. Reconcile uncertain claims before retrying speculative work.
