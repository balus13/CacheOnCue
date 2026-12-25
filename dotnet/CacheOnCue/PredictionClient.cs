using System.Globalization;
using System.Net;
using System.Net.Http.Headers;
using System.Text.Json;

namespace CacheOnCue;

public sealed record Scope(string Version, string Domain, string Source, string Cycle, string Revision, string Cutoff);
public sealed record Job(string Key, string Tier, string Due, string Deadline);
public sealed record Plan(Scope Scope, string Profile, string Reason, IReadOnlyList<Job> Jobs);

/// <summary>Optional planning for background work on a trusted loopback engine.</summary>
public sealed class PredictionClient : IDisposable
{
    private const int Limit = 1 << 20;
    private static readonly JsonSerializerOptions Json = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };
    private readonly HttpClient http;
    private readonly TimeProvider clock;
    private sealed record PlanReply(Scope Scope, string Profile, string Reason, Job[]? Jobs);
    private sealed record ClaimReply(string Admission, Job? Job);

    public PredictionClient(int port, string token, TimeSpan timeout, TimeProvider? clock = null)
    {
        if (port is < 1 or > 65535) throw new ArgumentOutOfRangeException(nameof(port));
        if (timeout < TimeSpan.FromMilliseconds(1) || timeout > TimeSpan.FromMinutes(1))
            throw new ArgumentOutOfRangeException(nameof(timeout));
        if (token is null || token.Length is < 32 or > 256 ||
            !token.All(c => char.IsAsciiLetterOrDigit(c) || "._~-".Contains(c)))
            throw new ArgumentException("Invalid engine token", nameof(token));

        this.clock = clock ?? TimeProvider.System;
        http = new HttpClient(new SocketsHttpHandler
        {
            AllowAutoRedirect = false,
            UseProxy = false,
            UseCookies = false
        })
        {
            BaseAddress = new Uri($"http://127.0.0.1:{port}/v1/"),
            MaxResponseContentBufferSize = Limit,
            Timeout = timeout
        };
        http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", token);
    }

    private async Task<T> PostAsync<T>(string path, byte[] body, CancellationToken ct) where T : class
    {
        if (body.Length > Limit) throw new InvalidDataException("Request exceeds 1 MiB");
        using var content = new ByteArrayContent(body);
        content.Headers.ContentType = new MediaTypeHeaderValue("application/json");
        using var response = await http.PostAsync(path, content, ct).ConfigureAwait(false);
        if (response.StatusCode != HttpStatusCode.OK)
            throw new HttpRequestException($"Engine returned HTTP {(int)response.StatusCode}", null, response.StatusCode);
        var bytes = await response.Content.ReadAsByteArrayAsync(ct).ConfigureAwait(false);
        return JsonSerializer.Deserialize<T>(bytes, Json) ?? throw new InvalidDataException("Missing response");
    }

    private static DateTimeOffset Instant(string text)
    {
        if (string.IsNullOrEmpty(text) || !text.EndsWith('Z') ||
            !DateTimeOffset.TryParseExact(text, ["yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.FFF'Z'"],
                CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var instant))
            throw new InvalidDataException("Invalid UTC instant");
        return instant;
    }

    public async Task<Plan> PlanAsync(JsonElement request, CancellationToken cancellation = default)
    {
        var scope = request.GetProperty("scope").Deserialize<Scope>(Json);
        if (scope is null || scope.Version != "v1" || string.IsNullOrEmpty(scope.Domain) ||
            string.IsNullOrEmpty(scope.Source) || string.IsNullOrEmpty(scope.Cycle) ||
            string.IsNullOrEmpty(scope.Cutoff) ||
            !long.TryParse(scope.Revision, NumberStyles.None, CultureInfo.InvariantCulture, out var revision) || revision <= 0)
            throw new InvalidDataException("Invalid plan scope");
        var keys = new HashSet<string>(StringComparer.Ordinal);
        foreach (var candidate in request.GetProperty("candidates").EnumerateArray())
        {
            var key = candidate.GetProperty("key").GetString();
            if (string.IsNullOrEmpty(key) || !keys.Add(key)) throw new InvalidDataException("Invalid candidates");
        }

        var reply = await PostAsync<PlanReply>("plan", JsonSerializer.SerializeToUtf8Bytes(request), cancellation)
            .ConfigureAwait(false);
        var jobs = reply.Jobs ?? [];
        if (reply.Scope != scope || reply.Profile is not ("ECONOMY" or "COVERAGE" or "DEMAND") ||
            (reply.Profile == "DEMAND" && jobs.Length != 0) || string.IsNullOrEmpty(reply.Reason))
            throw new InvalidDataException("Invalid plan");
        foreach (var job in jobs)
        {
            if (job is null || job.Tier != "HOT" || !keys.Remove(job.Key) || Instant(job.Due) >= Instant(job.Deadline))
                throw new InvalidDataException("Invalid job");
        }
        return new Plan(scope, reply.Profile, reply.Reason, Array.AsReadOnly(jobs));
    }

    public async Task<bool> PrepareAsync<T>(AsyncCache<T> cache, Plan plan, Job job,
        Func<string, bool> authorized, CancellationToken cancellation = default) where T : notnull
    {
        if (plan.Profile is not ("ECONOMY" or "COVERAGE") || job.Tier != "HOT" || !plan.Jobs.Contains(job))
            throw new ArgumentException("Job outside active plan", nameof(job));
        var start = Instant(job.Due);
        var end = Instant(job.Deadline);
        bool Eligible()
        {
            var now = clock.GetUtcNow();
            return now >= start && now < end && authorized(job.Key);
        }

        if (!Eligible()) return false;
        var data = JsonSerializer.SerializeToUtf8Bytes(new { plan.Scope, job.Key }, Json);
        ClaimReply claim;
        try { claim = await PostAsync<ClaimReply>("claim", data, cancellation).ConfigureAwait(false); }
        catch (HttpRequestException error) when (error.StatusCode == HttpStatusCode.Conflict) { return false; }
        if (claim.Admission != "ACCEPTED" || claim.Job != job || !Eligible()) return false;
        await cache.RefreshAsync(job.Key, cancellation).ConfigureAwait(false);
        return true;
    }

    public void Dispose() => http.Dispose();
}
