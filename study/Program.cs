using CacheOnCue;
using System.Diagnostics;

foreach (int n in new[]{1,8,32,64})
{
    int calls = 0;
    await using var cache = new AsyncCache<string>(new CacheOptions(1024,16,1024,
        TimeSpan.FromMinutes(1),TimeSpan.FromSeconds(30)),async (key,ct) =>
        {
            Interlocked.Increment(ref calls);
            await Task.Delay(2,ct);
            return key;
        });
    var times = new long[n*500];
    async Task Worker(int id)
    {
        var key = id.ToString();
        for (int i=0;i<500;i++)
        {
            var t = Stopwatch.GetTimestamp();
            if (i%10==0) cache.Invalidate(key);
            if ((await cache.ReadAsync(key)).Value != key) throw new InvalidOperationException();
            times[id*500+i] = (long)Stopwatch.GetElapsedTime(t).TotalNanoseconds;
        }
    }
    var start = Stopwatch.GetTimestamp();
    await Task.WhenAll(Enumerable.Range(0,n).Select(Worker));
    long elapsed = (long)Stopwatch.GetElapsedTime(start).TotalNanoseconds;
    Array.Sort(times);
    if(calls!=n*50) throw new InvalidOperationException();
    Console.WriteLine($"LOAD CSharp {n} {calls} {elapsed} {times[n*250-1]} {times[n*475-1]} {times[n*495-1]}");
}
