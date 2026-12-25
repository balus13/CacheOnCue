import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { AsyncCache, PredictionClient } from "../dist/index.js";

const input = JSON.parse(
  readFileSync(new URL("../../examples/engine/plan.json", import.meta.url)),
);
const client = new PredictionClient(
  Number(process.argv[2]),
  process.env.CACHEONCUE_TOKEN,
  5000,
  () => Date.parse("2024-05-15T00:00:01Z"),
);
let calls = 0;
const cache = new AsyncCache(
  async () => {
    calls++;
    return 17;
  },
  { capacity: 2, concurrency: 1, pending: 2, maxAgeMs: 60000, timeoutMs: 1000 },
);
try {
  const plan = await client.plan(input);
  assert.equal(plan.profile, "ECONOMY");
  assert.equal(plan.jobs.length, 1);
  const [job] = plan.jobs;
  const prepare = () =>
    client.prepare(cache, plan, job, (key) => key === "sku1");
  assert.equal(await prepare(), true);
  assert.equal(await prepare(), false);
  assert.equal((await cache.read("sku1")).value, 17);
  const replacement = await client.plan({
    ...input,
    scope: { ...input.scope, revision: "2" },
    offline: true,
  });
  assert.equal(replacement.profile, "DEMAND");
  assert.equal(replacement.jobs.length, 0);
  assert.equal(await prepare(), false);
  assert.equal(calls, 1);
  console.log(
    "PASS TypeScript JVM admission, duplicate suppression, local hit and revision replacement",
  );
} finally {
  await cache.close();
}
