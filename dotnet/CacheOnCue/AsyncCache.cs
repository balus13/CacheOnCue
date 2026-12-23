namespace CacheOnCue;

public sealed record Snapshot<T>(T Value, DateTimeOffset VerifiedAt) where T : notnull;

public sealed record CacheOptions(
    int Capacity,
    int Concurrency,
    int Pending,
    TimeSpan MaxAge,
    TimeSpan Timeout,
    TimeSpan RefreshAfter = default);

public sealed class CacheBusyException() : InvalidOperationException("Pending load limit reached") { }
public sealed class InvalidatedException() : InvalidOperationException("Superseded load") { }

/// <summary>A bounded cache for immutable values in one authorization scope.</summary>
public sealed class AsyncCache<T> : IAsyncDisposable where T : notnull
{
    private sealed record Entry(string Key, Snapshot<T> Snapshot)
    {
        public Task<Snapshot<T>> Hit { get; } = Task.FromResult(Snapshot);
        public DateTimeOffset Attempted { get; set; } = Snapshot.VerifiedAt;
    }

    private readonly object gate = new();
    private readonly CacheOptions options;
    private readonly Func<string, CancellationToken, Task<T>> source;
    private readonly TimeProvider clock;
    private readonly SemaphoreSlim slots;
    private readonly CancellationTokenSource shutdown = new();
    private readonly Dictionary<string, LinkedListNode<Entry>> entries = new();
    private readonly LinkedList<Entry> lru = new();
    private readonly Dictionary<string, Task<Snapshot<T>>> loads = new();
    private readonly HashSet<Task<Snapshot<T>>> pending = new();
    private readonly TaskCompletionSource stopped = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private bool closed;
    private long failures;

    public AsyncCache(CacheOptions options, Func<string, CancellationToken, Task<T>> source,
        TimeProvider? clock = null)
    {
        ArgumentNullException.ThrowIfNull(options);
        ArgumentNullException.ThrowIfNull(source);
        if (options.Capacity < 1 || options.Concurrency < 1 || options.Pending < 1 ||
            options.MaxAge < TimeSpan.Zero || options.RefreshAfter < TimeSpan.Zero ||
            options.Timeout < TimeSpan.FromMilliseconds(1) || options.Timeout.TotalMilliseconds > int.MaxValue)
            throw new ArgumentOutOfRangeException(nameof(options));
        this.options = options;
        this.source = source;
        this.clock = clock ?? TimeProvider.System;
        slots = new SemaphoreSlim(options.Concurrency);
    }

    public long BackgroundFailures { get { lock (gate) return failures; } }

    public Task<Snapshot<T>> ReadAsync(string key, CancellationToken cancellation = default) =>
        GetAsync(key, false, cancellation);

    public Task<Snapshot<T>> RefreshAsync(string key, CancellationToken cancellation = default) =>
        GetAsync(key, true, cancellation);

    private Task<Snapshot<T>> GetAsync(string key, bool force, CancellationToken cancellation)
    {
        // Preserve task-based error reporting even when validation fails synchronously.
        try
        {
            cancellation.ThrowIfCancellationRequested();
            Task<Snapshot<T>> shared;
            lock (gate)
            {
                ObjectDisposedException.ThrowIf(closed, this);
                if (!force && entries.TryGetValue(key, out var node))
                {
                    var entry = node.Value;
                    var now = clock.GetUtcNow();
                    var age = now - entry.Snapshot.VerifiedAt;
                    if (age >= TimeSpan.Zero && age <= options.MaxAge)
                    {
                        if (lru.First != node)
                        {
                            lru.Remove(node);
                            lru.AddFirst(node);
                        }
                        var interval = options.RefreshAfter;
                        if (interval > TimeSpan.Zero && age >= interval &&
                            (now < entry.Attempted || now - entry.Attempted >= interval) &&
                            !loads.ContainsKey(key) && pending.Count < options.Pending)
                        {
                            entry.Attempted = now;
                            _ = Start(key, true);
                        }
                        return entry.Hit;
                    }
                }
                shared = loads.TryGetValue(key, out var existing) ? existing : Start(key, false);
            }
            return WaitForLoad(shared, cancellation);
        }
        catch (OperationCanceledException) when (cancellation.IsCancellationRequested)
        {
            return Task.FromCanceled<Snapshot<T>>(cancellation);
        }
        catch (Exception error)
        {
            return Task.FromException<Snapshot<T>>(error);
        }
    }

    private static async Task<Snapshot<T>> WaitForLoad(Task<Snapshot<T>> shared, CancellationToken cancellation)
    {
        return await shared.WaitAsync(cancellation).ConfigureAwait(false);
    }

    // Register before invoking user code. A waiter never owns the shared cancellation token.
    private Task<Snapshot<T>> Start(string key, bool background)
    {
        if (pending.Count >= options.Pending) throw new CacheBusyException();
        var completion = new TaskCompletionSource<Snapshot<T>>(TaskCreationOptions.RunContinuationsAsynchronously);
        loads.Add(key, completion.Task);
        pending.Add(completion.Task);
        var deadline = CancellationTokenSource.CreateLinkedTokenSource(shutdown.Token);
        deadline.CancelAfter(options.Timeout);
        // Do not carry request-scoped AsyncLocal state into a shared loader.
        using (ExecutionContext.SuppressFlow())
            _ = Task.Run(() => LoadAsync(key, completion, deadline, background));
        return completion.Task;
    }

    private async Task LoadAsync(string key, TaskCompletionSource<Snapshot<T>> completion,
        CancellationTokenSource deadline, bool background)
    {
        using (deadline)
        {
            var token = deadline.Token;
            Snapshot<T>? result = null;
            Exception? error = null;
            try
            {
                await slots.WaitAsync(token).ConfigureAwait(false);
                try
                {
                    token.ThrowIfCancellationRequested();
                    var value = await source(key, token).ConfigureAwait(false);
                    token.ThrowIfCancellationRequested();
                    if (value is null) throw new InvalidOperationException("Missing snapshot value");
                    result = new Snapshot<T>(value, clock.GetUtcNow());
                }
                finally { slots.Release(); }
            }
            catch (Exception ex) { error = ex; }

            lock (gate)
            {
                var current = loads.TryGetValue(key, out var task) && task == completion.Task;
                if (current) loads.Remove(key);
                pending.Remove(completion.Task);
                if (closed) error = new ObjectDisposedException(nameof(AsyncCache<T>));
                else if (!current) error = new InvalidatedException();
                else if (token.IsCancellationRequested) error = new TimeoutException("Load timed out", error);

                if (error is null)
                {
                    Remove(key);
                    entries.Add(key, lru.AddFirst(new Entry(key, result!)));
                    if (lru.Count > options.Capacity) Remove(lru.Last!.Value.Key);
                    completion.SetResult(result!);
                }
                else
                {
                    if (background && current && !closed) failures++;
                    completion.SetException(error);
                    // Observe failures even if all waiting readers have left.
                    _ = completion.Task.Exception;
                }
            }
        }
    }

    private void Remove(string key)
    {
        if (entries.Remove(key, out var node)) lru.Remove(node);
    }

    public void Invalidate(string key)
    {
        lock (gate)
        {
            ObjectDisposedException.ThrowIf(closed, this);
            Remove(key);
            loads.Remove(key);
        }
    }

    public ValueTask DisposeAsync()
    {
        Task[] active;
        lock (gate)
        {
            if (closed) return new ValueTask(stopped.Task);
            closed = true;
            entries.Clear();
            lru.Clear();
            loads.Clear();
            active = pending.ToArray();
        }
        _ = StopAsync(active);
        return new ValueTask(stopped.Task);
    }

    private async Task StopAsync(Task[] active)
    {
        Exception? error = null;
        try { await shutdown.CancelAsync().ConfigureAwait(false); }
        catch (Exception ex) { error = ex; }
        await Task.WhenAll(active).ConfigureAwait(ConfigureAwaitOptions.SuppressThrowing);
        shutdown.Dispose();
        slots.Dispose();
        if (error is null) stopped.SetResult();
        else stopped.SetException(error);
    }
}
