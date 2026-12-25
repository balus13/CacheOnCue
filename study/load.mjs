import { AsyncCache } from "../typescript/dist/index.js";
import { setTimeout as delay } from "node:timers/promises";

if (process.env.RETENTION === "yes") {
  const cache = new AsyncCache(async () => new Uint8Array(16384), {
    capacity: 32,
    concurrency: 16,
    pending: 1024,
    timeoutMs: 30000,
    maxAgeMs: 60000,
  });
  for (let b = 0; b < 6; b++) {
    for (let i = 0; i < 1024; i++) {
      const k = b + "-" + i;
      if ((await cache.read(k)).value.length !== 16384) throw Error("value");
      if (i % 4 === 0) cache.invalidate(k);
    }
    await delay(0);
    global.gc();
    global.gc();
    const m = process.memoryUsage();
    console.log("HEAP TypeScript", b, m.heapUsed + m.arrayBuffers);
  }
  await cache.close();
} else if (process.env.SHARED_TEST === "yes") {
  let calls = 0;
  const cache = new AsyncCache(
    async () => {
      if (++calls === 1) throw Error("offline");
      await delay(5);
      return calls;
    },
    {
      capacity: 1024,
      concurrency: 16,
      pending: 1024,
      timeoutMs: 30000,
      maxAgeMs: 60000,
    },
  );
  await cache.read("x").then(
    () => {
      throw Error("missing failure");
    },
    (e) => {
      if (e.message !== "offline") throw e;
    },
  );
  for (let g = 2; g <= 21; g++) {
    if (g > 2) cache.invalidate("x");
    const values = await Promise.all(
      Array.from({ length: 128 }, () => cache.read("x")),
    );
    if (calls !== g || values.some((v) => v.value !== g))
      throw Error("generation");
  }
  await cache.close();
  console.log("SHARED TypeScript 21");
} else
  for (const n of process.env.WIDE === "yes"
    ? [128, 256, 512, 1024]
    : [1, 8, 32, 64]) {
    let calls = 0;
    const cache = new AsyncCache(
      async (key) => {
        calls++;
        await delay(2);
        return key;
      },
      {
        capacity: 1024,
        concurrency: 16,
        pending: 1024,
        timeoutMs: 30000,
        maxAgeMs: 60000,
      },
    );
    const times = [];
    const now = () => Number(process.hrtime.bigint());
    async function worker(key) {
      for (let i = 0; i < 500; i++) {
        const t = now();
        if (i % 10 === 0) cache.invalidate(key);
        if ((await cache.read(key)).value !== key) throw Error("value");
        times.push(now() - t);
      }
    }
    const start = now();
    await Promise.all(Array.from({ length: n }, (_, i) => worker(String(i))));
    const elapsed = now() - start;
    times.sort((a, b) => a - b);
    if (calls !== n * 50) throw Error("calls");
    console.log(
      "LOAD TypeScript",
      n,
      calls,
      elapsed,
      ...[50, 95, 99].map((p) => times[(times.length * p) / 100 - 1]),
    );
    await cache.close();
  }
