using CacheOnCue;
using System.Diagnostics;

if (Environment.GetEnvironmentVariable("RETENTION") == "yes")
{
    await using var sample = new AsyncCache<byte[]>(new CacheOptions(32, 16, 1024,
        TimeSpan.FromMinutes(1), TimeSpan.FromSeconds(30)), (_, _) => Task.FromResult(new byte[16384]));
    for (int b = 0; b < 6; b++)
    {
        for (int i = 0; i < 1024; i++)
        {
            string key = $"{b}-{i}";
            if ((await sample.ReadAsync(key)).Value.Length != 16384) throw new InvalidOperationException();
            if (i % 4 == 0) sample.Invalidate(key);
        }
        Console.WriteLine($"HEAP CSharp {b} {GC.GetTotalMemory(true)}");
    }
    return;
}
if (Environment.GetEnvironmentVariable("SHARED_TEST") == "yes")
{
    int count = 0;
    await using var shared = new AsyncCache<int>(new CacheOptions(1024, 16, 1024,
        TimeSpan.FromMinutes(1), TimeSpan.FromSeconds(30)), async (_, token) =>
        {
            int g = Interlocked.Increment(ref count);
            if (g == 1) throw new IOException("offline");
            await Task.Delay(5, token);
            return g;
        });
    try { await shared.ReadAsync("x"); throw new InvalidOperationException(); }
    catch (IOException) { }
    for (int g = 2; g <= 21; g++)
    {
        if (g > 2) shared.Invalidate("x");
        var values = await Task.WhenAll(Enumerable.Range(0, 128).Select(_ => shared.ReadAsync("x")));
        if (count != g || values.Any(v => v.Value != g)) throw new InvalidOperationException();
    }
    Console.WriteLine("SHARED CSharp 21");
    return;
}
var levels = Environment.GetEnvironmentVariable("WIDE") == "yes"
    ? new[] { 128, 256, 512, 1024 } : new[] { 1, 8, 32, 64 };
foreach (int n in levels)
{
    int calls = 0;
    await using var cache = new AsyncCache<string>(new CacheOptions(1024, 16, 1024,
        TimeSpan.FromMinutes(1), TimeSpan.FromSeconds(30)), async (key, ct) =>
        {
            Interlocked.Increment(ref calls);
            await Task.Delay(2, ct);
            return key;
        });
    var times = new long[n * 500];
    async Task Worker(int id)
    {
        var key = id.ToString();
        for (int i = 0; i < 500; i++)
        {
            var t = Stopwatch.GetTimestamp();
            if (i % 10 == 0) cache.Invalidate(key);
            if ((await cache.ReadAsync(key)).Value != key) throw new InvalidOperationException();
            times[id * 500 + i] = (long)Stopwatch.GetElapsedTime(t).TotalNanoseconds;
        }
    }
    var start = Stopwatch.GetTimestamp();
    await Task.WhenAll(Enumerable.Range(0, n).Select(Worker));
    long elapsed = (long)Stopwatch.GetElapsedTime(start).TotalNanoseconds;
    Array.Sort(times);
    if (calls != n * 50) throw new InvalidOperationException();
    Console.WriteLine($"LOAD CSharp {n} {calls} {elapsed} {times[n * 250 - 1]} {times[n * 475 - 1]} {times[n * 495 - 1]}");
}
