using CacheOnCue;
using System.Diagnostics;

var calls = 0;
await using var cache = new AsyncCache<int>(
    new CacheOptions(4, 1, 4, TimeSpan.FromMinutes(10), TimeSpan.FromSeconds(10)),
    (_, _) => Task.FromResult(++calls));
await cache.ReadAsync("x");
for (var pass = 0; pass < 6; pass++)
{
    const int count = 500000;
    var before = GC.GetAllocatedBytesForCurrentThread();
    var start = Stopwatch.GetTimestamp();
    for (var i = 0; i < count; i++)
    {
        var hit = cache.ReadAsync("x");
        if (!hit.IsCompletedSuccessfully || hit.Result.Value != 1) throw new InvalidOperationException();
    }
    var ns = Stopwatch.GetElapsedTime(start).TotalNanoseconds;
    var bytes = GC.GetAllocatedBytesForCurrentThread() - before;
    Console.WriteLine($"HIT {pass} {ns / count:F2} ns {bytes / count:F2} B");
}
if (calls != 1) throw new InvalidOperationException();
