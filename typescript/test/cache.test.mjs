import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { setImmediate as tick } from "node:timers/promises";
import {
  AsyncCache,
  CacheBusy,
  CacheClosed,
  Invalidated,
} from "../dist/index.js";

const config = {
  capacity: 2,
  concurrency: 2,
  pending: 2,
  maxAgeMs: 60000,
  timeoutMs: 2000,
};

test("shared freshness, rollback and manual refresh trace", async (t) => {
  let now = 0,
    calls = 0;
  const c = new AsyncCache(async () => ++calls, { ...config, now: () => now });
  t.after(() => c.close());
  const trace = readFileSync(
    new URL("../../conformance/cache.csv", import.meta.url),
    "utf8",
  );
  const rows = trace.trim().split(/\r?\n/).slice(1);
  assert.ok(rows.length >= 7);
  for (const row of rows) {
    const [name, seconds, op, expected] = row.split(",");
    now = Number(seconds) * 1000;
    if (op === "INVALIDATE_READ") c.invalidate("k");
    const s = await (op === "REFRESH" ? c.refresh("k") : c.read("k"));
    assert.equal(s.value, Number(expected), name);
  }
});

test("32 readers share work despite one cancellation", async (t) => {
  let calls = 0;
  const gate = Promise.withResolvers();
  const c = new AsyncCache(async () => {
    calls++;
    return gate.promise;
  }, config);
  t.after(() => c.close());
  const ac = new AbortController();
  const first = c.read("x", ac.signal);
  const rest = Array.from({ length: 31 }, () => c.read("x"));
  ac.abort();
  await assert.rejects(first, { name: "AbortError" });
  gate.resolve(17);
  for (const s of await Promise.all(rest)) assert.equal(s.value, 17);
  assert.equal(calls, 1);
});

test("detached load cannot replace a newer snapshot", async (t) => {
  const gate = Promise.withResolvers();
  let calls = 0;
  const c = new AsyncCache(
    async () => (++calls === 1 ? gate.promise : 2),
    config,
  );
  t.after(() => c.close());
  const old = c.read("x");
  await tick();
  c.invalidate("x");
  assert.equal((await c.read("x")).value, 2);
  gate.resolve(1);
  await assert.rejects(old, Invalidated);
  assert.equal((await c.read("x")).value, 2);
});

test("queue saturation and shutdown", async () => {
  let calls = 0;
  const c = new AsyncCache(
    async (_, signal) => {
      calls++;
      return new Promise((_, reject) =>
        signal.addEventListener("abort", () => reject(signal.reason)),
      );
    },
    { ...config, concurrency: 1 },
  );
  const running = assert.rejects(c.read("a"), CacheClosed);
  const queued = assert.rejects(c.read("b"), CacheClosed);
  await assert.rejects(c.read("c"), CacheBusy);
  await c.close();
  await Promise.all([running, queued]);
  await assert.rejects(c.read("a"), CacheClosed);
  assert.equal(calls, 1);
});

test("timeout includes queue wait and releases capacity", async (t) => {
  const c = new AsyncCache(
    async (key, signal) => {
      if (key === "ok") return 1;
      return new Promise((_, reject) =>
        signal.addEventListener("abort", () => reject(signal.reason)),
      );
    },
    { ...config, concurrency: 1, timeoutMs: 20 },
  );
  t.after(() => c.close());
  await Promise.all(
    ["a", "b"].map((k) => assert.rejects(c.read(k), { name: "TimeoutError" })),
  );
  assert.equal((await c.read("ok")).value, 1);
});

test("LRU eviction", async (t) => {
  let calls = 0;
  const c = new AsyncCache(async () => ++calls, config);
  t.after(() => c.close());
  const values = [];
  for (const key of "abacb") values.push((await c.read(key)).value);
  assert.deepEqual(values, [1, 2, 1, 3, 4]);
});

test("background failure retains snapshot and throttles automatic retries", async (t) => {
  let now = 0,
    calls = 0;
  const c = new AsyncCache(
    async () => {
      if (++calls === 2) throw Error("offline");
      return calls;
    },
    { ...config, now: () => now, refreshAfterMs: 10 },
  );
  t.after(() => c.close());
  const first = await c.read("x");
  now = 10;
  assert.equal(await c.read("x"), first);
  await tick();
  assert.equal(c.backgroundFailures, 1);
  assert.equal(await c.read("x"), first);
  await tick();
  assert.equal(calls, 2);
  now = 20;
  assert.equal(await c.read("x"), first);
  await tick();
  assert.equal((await c.read("x")).value, 3);
});

test("an invalidated background load is not a failure", async (t) => {
  for (const fail of [false, true]) {
    let now = 0,
      calls = 0,
      finish;
    const gate = new Promise((resolve) => (finish = resolve));
    const c = new AsyncCache(
      async () => {
        if (++calls === 2) {
          await gate;
          if (fail) throw Error("late");
        }
        return calls;
      },
      { ...config, now: () => now, refreshAfterMs: 10 },
    );
    t.after(() => c.close());
    await c.read("x");
    now = 10;
    await c.read("x");
    await tick();
    c.invalidate("x");
    finish();
    await tick();
    assert.equal(c.backgroundFailures, 0);
    assert.equal((await c.read("x")).value, 3);
  }
});

test("repeated reads keep recency across invalidation and replacement", async (t) => {
  let calls = 0;
  const cache = new AsyncCache(async () => ++calls, config);
  t.after(() => cache.close());
  const values = [];
  for (const key of "abbaaa") values.push((await cache.read(key)).value);
  cache.invalidate("a");
  for (const key of "aacabb") values.push((await cache.read(key)).value);
  assert.deepEqual(values, [1, 2, 2, 1, 1, 1, 3, 3, 4, 3, 5, 5]);
});
