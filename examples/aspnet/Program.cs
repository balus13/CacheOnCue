using System.Net;
using CacheOnCue;

var testing = args.Contains("--test");
var builder = WebApplication.CreateBuilder(Array.Empty<string>());
builder.WebHost.ConfigureKestrel(options => options.Listen(IPAddress.Loopback, testing ? 0 : 5080));
var calls = 0;
builder.Services.AddSingleton(_ => new AsyncCache<Item>(
    new CacheOptions(64, 4, 16, TimeSpan.FromMinutes(1), TimeSpan.FromSeconds(3)),
    async (key, token) =>
    {
        var generation = Interlocked.Increment(ref calls);
        await Task.Delay(20, token);
        return new Item(key, 17, generation);
    }));

var app = builder.Build();
var cache = app.Services.GetRequiredService<AsyncCache<Item>>();

static bool Valid(string key) => key.Length is >= 4 and <= 9 &&
    key.StartsWith("sku", StringComparison.Ordinal) && key[3] != '0' && key[3..].All(char.IsAsciiDigit);

app.MapGet("/inventory/{key}", async Task<IResult> (string key, bool? refresh, CancellationToken ct) =>
{
    if (!Valid(key)) return Results.BadRequest();
    try
    {
        var snapshot = refresh == true ? await cache.RefreshAsync(key, ct) : await cache.ReadAsync(key, ct);
        return Results.Ok(snapshot.Value);
    }
    catch (CacheBusyException) { return Results.StatusCode(503); }
    catch (TimeoutException) { return Results.StatusCode(504); }
});
app.MapDelete("/inventory/{key}", (string key) =>
{
    if (!Valid(key)) return Results.BadRequest();
    cache.Invalidate(key);
    return Results.NoContent();
});

if (!testing)
{
    await app.RunAsync();
    return;
}

try
{
    await app.StartAsync();
    using var http = new HttpClient { BaseAddress = new Uri(app.Urls.Single()), Timeout = TimeSpan.FromSeconds(10) };
    const string path = "/inventory/sku1";
    var reads = await Task.WhenAll(Enumerable.Range(0, 12).Select(_ => http.GetFromJsonAsync<Item>(path)));
    if (reads.Any(item => item?.Generation != 1)) throw new Exception("Duplicate inventory load");
    if ((await http.GetFromJsonAsync<Item>(path + "?refresh=true"))?.Generation != 2)
        throw new Exception("Refresh failed");
    using var deleted = await http.DeleteAsync(path);
    if (deleted.StatusCode != HttpStatusCode.NoContent ||
        (await http.GetFromJsonAsync<Item>(path))?.Generation != 3) throw new Exception("Invalidation failed");
    using var bad = await http.GetAsync("/inventory/invalid");
    if (bad.StatusCode != HttpStatusCode.BadRequest || calls != 3) throw new Exception("Validation failed");
}
finally
{
    await app.StopAsync();
    await app.DisposeAsync();
}
try { await cache.ReadAsync("sku1"); throw new Exception("Cache still open"); }
catch (ObjectDisposedException) { Console.WriteLine("PASS ASP.NET Core HTTP and cache shutdown"); }

sealed record Item(string Key, int Quantity, int Generation);
