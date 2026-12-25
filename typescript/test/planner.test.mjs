import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import { once } from "node:events";
import { AsyncCache, EngineError, PredictionClient } from "../dist/index.js";

const input = JSON.parse(
  readFileSync(new URL("../../examples/engine/plan.json", import.meta.url)),
);
const token = "x".repeat(32);
const job = {
  key: "sku1",
  tier: "HOT",
  due: "2024-05-15T00:00:00Z",
  deadline: "2024-05-15T00:05:00Z",
};
const reply = {
  scope: input.scope,
  profile: "ECONOMY",
  reason: "SELECTED",
  jobs: [job],
};

async function engine(t, handler, clock = () => Date.parse(job.due)) {
  const server = createServer((req, res) => {
    assert.equal(req.method, "POST");
    assert.equal(req.headers.authorization, "Bearer " + token);
    req.resume();
    handler(req, res);
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => server.close());
  return new PredictionClient(server.address().port, token, 2000, clock);
}

test("invalid scope, unknown or repeated keys and malformed windows are rejected", async (t) => {
  let response;
  const client = await engine(t, (_, res) => res.end(JSON.stringify(response)));
  for (const patch of [
    { scope: {} },
    { jobs: [job, job] },
    { jobs: [{ ...job, key: "foreign" }] },
    { profile: "DEMAND" },
    { jobs: [{ ...job, deadline: job.due }] },
    { jobs: [{ ...job, due: "today" }] },
  ]) {
    response = { ...reply, ...patch };
    await assert.rejects(client.plan(input), EngineError);
  }
});

test("exact admission, access recheck, deadline and no implicit retries", async (t) => {
  let now = Date.parse(job.due),
    calls = 0,
    claims = 0;
  const client = await engine(
    t,
    (req, res) => {
      if (req.url === "/v1/plan") return res.end(JSON.stringify(reply));
      assert.equal(req.url, "/v1/claim");
      claims++;
      if (claims === 4) return res.writeHead(503).end();
      res.end(
        JSON.stringify({
          admission: "ACCEPTED",
          job: claims === 2 ? { ...job, key: "other" } : job,
        }),
      );
    },
    () => now,
  );
  const cache = new AsyncCache(async () => ++calls, {
    capacity: 2,
    concurrency: 1,
    pending: 2,
    timeoutMs: 1000,
    maxAgeMs: 1000,
  });
  t.after(() => cache.close());
  const plan = await client.plan(input);
  let checks = 0;
  const prepare = (auth = () => true) => client.prepare(cache, plan, job, auth);
  assert.equal(await prepare(() => false), false);
  assert.equal(await prepare(() => ++checks === 1), false);
  assert.equal(await prepare(), false);
  assert.equal(calls, 0);
  assert.equal(await prepare(), true);
  await assert.rejects(prepare(), EngineError);
  now = Date.parse(job.deadline);
  assert.equal(await prepare(), false);
  assert.equal(claims, 4);
  assert.equal((await cache.read(job.key)).value, 1);
  assert.equal(calls, 1);
});

test("redirects and oversized replies fail closed", async (t) => {
  let requests = 0;
  const client = await engine(t, (_, res) => {
    if (++requests === 1) res.writeHead(307, { Location: "/other" }).end();
    else res.end("x".repeat(1048577));
  });
  await assert.rejects(client.plan(input), EngineError);
  assert.equal(requests, 1);
  await assert.rejects(client.plan(input), EngineError);
});
