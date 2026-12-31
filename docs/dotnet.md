# CacheOnCue for .NET 3.0.1

The package targets .NET 10 LTS. A separate .NET 11 consumer uses the same package. The C# SDK uses the standard library, with an optional HTTP client for a trusted local Prediction Engine. Ordinary reads require no JVM or network service.

## Install from [NuGet](https://www.nuget.org/packages/CacheOnCue/3.0.1)

In your project directory, run `dotnet add package CacheOnCue --version 3.0.1`.

## Build and run from source

From a CacheOnCue source checkout on Linux or macOS, run the following commands in the repository root.

```sh
bash scripts/verify_dotnet.sh
./gradlew :cacheoncue-engine:verifyDotNet
```

The script creates a private NuGet feed in a temporary directory, restores both consumers from it, runs the cache checks and exercises ASP.NET Core on an ephemeral loopback port. It copies the package to dotnet/bin. The Gradle command additionally requires a JDK 17 or 21 and runs the compiled client against the JVM with a fixed clock. No registry upload takes place.

To test the locally built package in a separate .NET 10 application, specify the local directory.

```sh
dotnet add package CacheOnCue --version 3.0.1 --source /absolute/path/to/CacheOnCue/dotnet/bin
```

## Local snapshots

```csharp
using CacheOnCue;

await using var cache = new AsyncCache<int>(
    new CacheOptions(64, 4, 16, TimeSpan.FromMinutes(1), TimeSpan.FromSeconds(3),
        RefreshAfter: TimeSpan.FromSeconds(15)),
    (key, token) => Task.FromResult(17));

var first = await cache.ReadAsync("sku1");
Console.WriteLine(first.Value);
await cache.RefreshAsync("sku1");
cache.Invalidate("sku1");
```

Create a long-lived cache for each authorization scope and check access before every operation. Keys should distinguish tenant, user, permissions and schema version where relevant. The loader receives a shared cancellation token and runs without the caller's execution context. Pass dependencies explicitly and return immutable, non-null values.

- ReadAsync accepts ages from zero through MaxAge inclusive. A clock rollback past the verification timestamp forces a load. RefreshAsync bypasses freshness checks. Both share work already in progress for a key.
- RefreshAfter defaults to zero, disabling automatic refresh. Otherwise a hit can return immediately during background refresh. Failures retain the last usable snapshot and increment BackgroundFailures. The interval throttles automatic retries.
- Capacity limits LRU entries. Pending limits queued, active and detached loads. A smaller Pending value caps effective concurrency. A saturated miss throws CacheBusyException. The load timeout includes the queue wait. Loaders must observe cancellation. A non-cooperative loader can delay timeout reporting and shutdown.
- Cancelling a waiter stops only its own wait. Invalidate detaches a pending load so a late completion cannot replace newer data. DisposeAsync cancels all remaining loads and waits for them to settle. Never dispose the cache from a loader.
- Instances in separate processes do not share data or coordinate invalidation.

## ASP.NET Core

After verification, run the inventory service from the repository root.

```sh
dotnet examples/aspnet/bin/Release/net10.0/Inventory.dll
```

From another terminal, try a read, forced refresh and invalidation.

```sh
curl http://127.0.0.1:5080/inventory/sku1
curl 'http://127.0.0.1:5080/inventory/sku1?refresh=true'
curl -X DELETE http://127.0.0.1:5080/inventory/sku1
```

The example uses synthetic inventory, no authentication and a singleton managed by dependency injection. Keep the service on loopback.

## Optional worker

Construct a PredictionClient with a loopback port, private token and timeout. Pass a v1 ProtoJSON JsonElement to PlanAsync. Supply the revision as a decimal string. Schedule each returned job in its UTC window. The example at examples/engine/plan.json uses historical dates and needs the test clock.

PrepareAsync checks the window and host authorization before and after one claim. Only an exact ACCEPTED job triggers RefreshAsync. False means skipped, including an obsolete claim (HTTP 409). Stop speculative work on exceptions. Do not retry a lost claim because it may already have consumed quota. Keep tokens out of logs. The engine owns forecasting and admission. The SDK is not a durable scheduler.

Run `bash study/hot-dotnet.sh` with .NET 10 on Linux. A warm single-key loop
checks the hit result, synchronous completion and source-call count. Local Release
runs measured 72 bytes per hit before completed-task reuse and 0 after, using the
current thread allocation counter over six batches of 500,000 reads. Each resident
entry now retains one completed task. This trades retained memory for fewer short-lived
allocations. The result does not cover misses, scheduler latency or full-process RSS.
