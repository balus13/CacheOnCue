export interface Options {
  capacity: number;
  concurrency: number;
  pending: number;
  maxAgeMs: number;
  timeoutMs: number;
  refreshAfterMs?: number;
  now?: () => number;
}

export type Snapshot<V> = Readonly<{ value: V; verifiedAt: number }>;
export type Source<V> = (key: string, signal: AbortSignal) => Promise<V>;
export class CacheBusy extends Error {}
export class CacheClosed extends Error {}
export class Invalidated extends Error {}

type Entry<V> = { snapshot: Snapshot<V>; attempted: number };
type Load<V> = { controller: AbortController; result: Promise<Snapshot<V>> };

// Abort the caller's wait without cancelling other readers of the same key.
function wait<T>(promise: Promise<T>, signal?: AbortSignal): Promise<T> {
  if (!signal) return promise;
  return new Promise((resolve, reject) => {
    const abort = () => reject(signal.reason);
    signal.addEventListener("abort", abort, { once: true });
    promise
      .then(resolve, reject)
      .finally(() => signal.removeEventListener("abort", abort));
    if (signal.aborted) abort();
  });
}

export class AsyncCache<V> {
  readonly #options: Readonly<Options>;
  readonly #source: Source<V>;
  readonly #now: () => number;
  readonly #entries = new Map<string, Entry<V>>();
  readonly #loads = new Map<string, Load<V>>();
  readonly #tasks = new Set<Load<V>>();
  readonly #queue = new Set<() => void>();
  #mostRecent: string | undefined;
  #running = 0;
  #closed = false;
  #failures = 0;

  constructor(source: Source<V>, options: Options) {
    const {
      capacity,
      concurrency,
      pending,
      maxAgeMs,
      timeoutMs,
      refreshAfterMs = 0,
    } = options;
    if (
      ![
        capacity,
        concurrency,
        pending,
        maxAgeMs,
        timeoutMs,
        refreshAfterMs,
      ].every(Number.isSafeInteger) ||
      capacity < 1 ||
      concurrency < 1 ||
      pending < 1 ||
      maxAgeMs < 0 ||
      timeoutMs < 1 ||
      timeoutMs > 2147483647 ||
      refreshAfterMs < 0
    ) {
      throw new RangeError("Invalid cache configuration");
    }
    this.#options = { ...options };
    this.#source = source;
    this.#now = options.now ?? Date.now;
  }

  get backgroundFailures(): number {
    return this.#failures;
  }

  #check(signal?: AbortSignal): void {
    if (this.#closed) throw new CacheClosed("Cache closed");
    signal?.throwIfAborted();
  }

  async read(key: string, signal?: AbortSignal): Promise<Snapshot<V>> {
    this.#check(signal);
    const entry = this.#entries.get(key);
    const now = this.#now();
    const age = entry ? now - entry.snapshot.verifiedAt : -1;
    if (!entry || !(age >= 0 && age <= this.#options.maxAgeMs))
      return this.refresh(key, signal);
    if (this.#mostRecent !== key) {
      this.#entries.delete(key);
      this.#entries.set(key, entry);
      this.#mostRecent = key;
    }
    const interval = this.#options.refreshAfterMs;
    if (
      interval &&
      age >= interval &&
      (now < entry.attempted || now - entry.attempted >= interval) &&
      !this.#loads.has(key) &&
      this.#tasks.size < this.#options.pending
    ) {
      entry.attempted = now;
      // The load itself records a failure. Nobody awaits this promise.
      this.#start(key, true).catch(() => undefined);
    }
    return entry.snapshot;
  }

  async refresh(key: string, signal?: AbortSignal): Promise<Snapshot<V>> {
    this.#check(signal);
    return wait(this.#loads.get(key)?.result ?? this.#start(key), signal);
  }

  #start(key: string, background = false): Promise<Snapshot<V>> {
    if (this.#tasks.size >= this.#options.pending)
      throw new CacheBusy("Pending limit reached");
    const controller = new AbortController();
    const timer = setTimeout(
      () =>
        controller.abort(new DOMException("Load timed out", "TimeoutError")),
      this.#options.timeoutMs,
    );
    // Register before executing any user code, including synchronous loaders.
    const result: Promise<Snapshot<V>> = Promise.resolve()
      .then(() => this.#load(key, controller))
      .catch((error: unknown) => {
        // Invalidation and close detach the load. Its outcome is no longer a failure.
        if (background && this.#loads.get(key) === task) this.#failures++;
        throw error;
      })
      .finally(() => {
        clearTimeout(timer);
        this.#tasks.delete(task);
        if (this.#loads.get(key) === task) this.#loads.delete(key);
      });
    const task: Load<V> = { controller, result };
    this.#tasks.add(task);
    this.#loads.set(key, task);
    return result;
  }

  async #acquire(signal: AbortSignal): Promise<void> {
    signal.throwIfAborted();
    if (this.#running < this.#options.concurrency) {
      this.#running++;
      return;
    }
    await new Promise<void>((resolve, reject) => {
      const grant = () => {
        signal.removeEventListener("abort", abort);
        resolve();
      };
      const abort = () => {
        this.#queue.delete(grant);
        reject(signal.reason);
      };
      this.#queue.add(grant);
      signal.addEventListener("abort", abort, { once: true });
    });
  }

  async #load(key: string, controller: AbortController): Promise<Snapshot<V>> {
    const { signal } = controller;
    await this.#acquire(signal);
    try {
      signal.throwIfAborted();
      const value = await this.#source(key, signal);
      signal.throwIfAborted();
      if (this.#loads.get(key)?.controller !== controller)
        throw new Invalidated("Superseded load");
      if (value == null) throw new TypeError("Missing snapshot value");
      const snapshot = Object.freeze({ value, verifiedAt: this.#now() });
      this.#entries.delete(key);
      this.#entries.set(key, { snapshot, attempted: snapshot.verifiedAt });
      this.#mostRecent = key;
      if (this.#entries.size > this.#options.capacity) {
        const oldest = this.#entries.keys().next();
        if (!oldest.done) this.#entries.delete(oldest.value);
      }
      return snapshot;
    } finally {
      const next = this.#queue.values().next();
      if (next.done) this.#running--;
      else {
        this.#queue.delete(next.value);
        next.value();
      }
    }
  }

  invalidate(key: string): void {
    this.#check();
    this.#entries.delete(key);
    this.#loads.delete(key);
    if (this.#mostRecent === key) this.#mostRecent = undefined;
  }

  async close(): Promise<void> {
    this.#closed = true;
    this.#mostRecent = undefined;
    this.#entries.clear();
    this.#loads.clear();
    const active = [...this.#tasks];
    for (const task of active)
      task.controller.abort(new CacheClosed("Cache closed"));
    await Promise.allSettled(active.map((task) => task.result));
  }
}
