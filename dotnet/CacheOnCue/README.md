# CacheOnCue for .NET 10

Cache snapshots in memory, share concurrent loads for the same key and refresh in the background.
The optional prediction client connects to a separate JVM engine. Local reads work without Java.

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

Check authorization before each read. Include the tenant, user and permission scope in cache keys.
A cached snapshot can be stale. Invalidate it after a write and use an explicit refresh when needed.

[SDK guide](https://github.com/balus13/CacheOnCue/blob/main/docs/dotnet.md) · [Report a vulnerability](https://github.com/balus13/CacheOnCue/security/advisories/new)
