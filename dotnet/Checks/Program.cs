using System.Net;
using System.Text.Json;
using System.Text.Json.Nodes;
using CacheOnCue;

var config = new CacheOptions(2, 2, 2, TimeSpan.FromMinutes(1), TimeSpan.FromSeconds(5));

if (args.Length == 1)
{
    await Engine(int.Parse(args[0]));
    return;
}

await Trace();
await Shared();
await Detached();
await QueueAndClose();
await Expiry();
await Eviction();
await Background();

static void Check(bool value, string message)
{
    if (!value) throw new InvalidOperationException(message);
}

static async Task Expect<TException>(Task operation) where TException : Exception
{
    try { await operation.WaitAsync(TimeSpan.FromSeconds(10)); }
    catch (TException) { return; }
    throw new InvalidOperationException($"Expected {typeof(TException).Name}");
}

async Task Trace()
{
    var clock = new ManualClock();
    var calls = 0;
    await using var cache = new AsyncCache<int>(config, (_, _) => Task.FromResult(++calls), clock);
    var rows = File.ReadAllLines("conformance/cache.csv");
    Check(rows.Length >= 8, "Missing freshness cases");
    foreach (var row in rows.Skip(1))
    {
        var f = row.Split(',');
        clock.Set(DateTimeOffset.FromUnixTimeSeconds(long.Parse(f[1])));
        if (f[2] == "INVALIDATE_READ") cache.Invalidate("sku1");
        var entry = f[2] switch
        {
            "READ" or "INVALIDATE_READ" => await cache.ReadAsync("sku1"),
            "REFRESH" => await cache.RefreshAsync("sku1"),
            _ => throw new InvalidDataException(row)
        };
        Check(entry.Value == int.Parse(f[3]), row);
    }
    Console.WriteLine($"PASS {rows.Length - 1} shared cache cases");
}

async Task Shared()
{
    var calls = 0;
    var gate = new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
    await using var cache = new AsyncCache<int>(config, (_, token) =>
    {
        Interlocked.Increment(ref calls);
        return gate.Task.WaitAsync(token);
    });
    using var cancel = new CancellationTokenSource();
    var first = cache.ReadAsync("k", cancel.Token);
    var others = Enumerable.Range(1, 31).Select(_ => cache.ReadAsync("k")).ToArray();
    cancel.Cancel();
    await Expect<OperationCanceledException>(first);
    gate.SetResult(17);
    var all = await Task.WhenAll(others);
    Check(calls == 1 && all.All(s => s.Value == 17), "Duplicate load");
    Console.WriteLine("PASS 32 readers, one cancellation and one source call");
}

async Task Detached()
{
    var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
    var gate = new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
    var calls = 0;
    await using var cache = new AsyncCache<int>(config, (_, token) =>
    {
        if (Interlocked.Increment(ref calls) != 1) return Task.FromResult(2);
        started.SetResult();
        return gate.Task.WaitAsync(token);
    });
    var old = cache.ReadAsync("k");
    await started.Task.WaitAsync(TimeSpan.FromSeconds(3));
    cache.Invalidate("k");
    Check((await cache.ReadAsync("k")).Value == 2, "Replacement missing");
    gate.SetResult(1);
    await Expect<InvalidatedException>(old);
    Check((await cache.ReadAsync("k")).Value == 2 && calls == 2, "Stale write");
    Console.WriteLine("PASS detached completion");
}

async Task QueueAndClose()
{
    var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
    var calls = 0;
    await using var cache = new AsyncCache<int>(config with { Concurrency = 1 }, async (_, token) =>
    {
        Interlocked.Increment(ref calls);
        started.TrySetResult();
        await Task.Delay(Timeout.Infinite, token);
        return 1;
    });
    var running = cache.ReadAsync("a");
    await started.Task.WaitAsync(TimeSpan.FromSeconds(3));
    var queued = cache.ReadAsync("b");
    await Expect<CacheBusyException>(cache.ReadAsync("c"));
    await cache.DisposeAsync();
    await Expect<ObjectDisposedException>(running);
    await Expect<ObjectDisposedException>(queued);
    await Expect<ObjectDisposedException>(cache.ReadAsync("a"));
    Check(calls == 1, "Queued source ran after shutdown");
    Console.WriteLine("PASS pending bound and shutdown");
}

async Task Expiry()
{
    await using var cache = new AsyncCache<int>(config with { Timeout = TimeSpan.FromMilliseconds(50) },
        async (_, token) =>
        {
            await Task.Delay(Timeout.Infinite, token);
            return 1;
        });
    try { await cache.ReadAsync("a"); }
    catch (TimeoutException) { Console.WriteLine("PASS load timeout"); return; }
    throw new InvalidOperationException("Missing timeout");
}

async Task Eviction()
{
    var calls = 0;
    await using var cache = new AsyncCache<int>(config, (_, _) => Task.FromResult(++calls));
    var actual = new List<int>();
    foreach (var key in new[] { "a", "b", "a", "c", "b" }) actual.Add((await cache.ReadAsync(key)).Value);
    Check(actual.SequenceEqual(new[] { 1, 2, 1, 3, 4 }), "LRU order");
    Console.WriteLine("PASS LRU eviction");
}

async Task Background()
{
    var clock = new ManualClock();
    var calls = 0;
    await using var cache = new AsyncCache<int>(config with { RefreshAfter = TimeSpan.FromSeconds(10) },
        (_, _) => Interlocked.Increment(ref calls) == 2
            ? Task.FromException<int>(new IOException("Offline"))
            : Task.FromResult(calls), clock);
    var first = await cache.ReadAsync("k");
    clock.Set(DateTimeOffset.FromUnixTimeSeconds(10));
    Check(await cache.ReadAsync("k") == first, "Lost warm entry");
    using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(3));
    while (cache.BackgroundFailures == 0) await Task.Delay(5, limit.Token);
    Check(await cache.ReadAsync("k") == first && calls == 2, "Unexpected retry");
    clock.Set(DateTimeOffset.FromUnixTimeSeconds(20));
    while ((await cache.ReadAsync("k")).Value != 3) await Task.Delay(5, limit.Token);
    Check(calls == 3 && cache.BackgroundFailures == 1, "Refresh recovery");
    Console.WriteLine("PASS background retry throttling and recovery");
}

async Task Engine(int port)
{
    var clock = new ManualClock();
    clock.Set(DateTimeOffset.Parse("2024-05-15T00:00:01Z"));
    using var client = new PredictionClient(port, Environment.GetEnvironmentVariable("CACHEONCUE_TOKEN")
        ?? throw new InvalidOperationException("Missing token"), TimeSpan.FromSeconds(5), clock);
    var input = JsonNode.Parse(File.ReadAllText("examples/engine/plan.json"))!;
    var plan = await client.PlanAsync(JsonSerializer.SerializeToElement(input));
    Check(plan.Profile == "ECONOMY", "Unexpected profile");
    var job = plan.Jobs.Single();
    var calls = 0;
    await using var cache = new AsyncCache<int>(config, (_, _) =>
    {
        Interlocked.Increment(ref calls);
        return Task.FromResult(17);
    }, clock);
    Task<bool> Prepare() => client.PrepareAsync(cache, plan, job, key => key == "sku1");
    Check(!await client.PrepareAsync(cache, plan, job, _ => false), "Denied key claimed");
    clock.Set(DateTimeOffset.Parse(job.Deadline));
    Check(!await Prepare(), "Deadline accepted");
    clock.Set(DateTimeOffset.Parse(job.Due));
    Check(await Prepare() && !await Prepare(), "Admission mismatch");
    Check((await cache.ReadAsync("sku1")).Value == 17 && calls == 1, "Missing cache hit");
    input["offline"] = true;
    input["scope"]!["revision"] = "2";
    var next = await client.PlanAsync(JsonSerializer.SerializeToElement(input));
    Check(next.Profile == "DEMAND" && next.Jobs.Count == 0, "Replacement mismatch");
    try { await Prepare(); throw new InvalidOperationException("Old revision accepted"); }
    catch (HttpRequestException ex) when (ex.StatusCode == HttpStatusCode.Conflict) { }
    Check(calls == 1, "Duplicate load");
    Console.WriteLine("PASS .NET JVM admission, deadline, local hit and obsolete revision");
}

sealed class ManualClock : TimeProvider
{
    private long ticks = DateTimeOffset.UnixEpoch.Ticks;
    public void Set(DateTimeOffset value) => Interlocked.Exchange(ref ticks, value.UtcTicks);
    public override DateTimeOffset GetUtcNow() => new(Interlocked.Read(ref ticks), TimeSpan.Zero);
}
