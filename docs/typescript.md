# CacheOnCue for TypeScript 3.0.0

The [Node.js SDK](https://www.npmjs.com/package/cacheoncue) targets Node 22 or later. It provides ESM and declarations with no third-party runtime dependencies. The [NestJS example](../examples/nestjs/inventory.ts) is a separate application. Install with `npm install --save-exact cacheoncue@3.0.0`. The source checks below build their own copy.

## Try it locally

From the repository root with Node, npm and Bash installed, run the [verification script](../scripts/verify_typescript.sh). It builds a temporary copy, runs the SDK and NestJS HTTP tests and leaves compiled SDK files in typescript/dist. npm needs registry access for build tools and the separate demo. The JVM check also needs JDK 17 or 21.

```sh
bash scripts/verify_typescript.sh
./gradlew :cacheoncue-engine:verifyTypeScript
```

To keep the local demo running, build the SDK first with the script above, then run the following from the repository root.

```sh
cd examples/nestjs
npm install --ignore-scripts --install-links
npm run build
npm start
```

On another terminal use the synthetic inventory endpoint. With no authentication, the example is for loopback use only.

```sh
curl http://127.0.0.1:3000/inventory/sku1
curl 'http://127.0.0.1:3000/inventory/sku1?refresh=true'
curl -X DELETE http://127.0.0.1:3000/inventory/sku1
```

## Local snapshots

Install the built module from the directory, as in the [demo manifest](../examples/nestjs/package.json). This example assumes an ESM application with top-level await.

```ts
import { AsyncCache } from 'cacheoncue'

const cache = new AsyncCache(async (key, signal) => {
  signal.throwIfAborted()
  return Object.freeze({ key, quantity: 17 })
}, { capacity: 64, concurrency: 4, pending: 16, timeoutMs: 3000,
     maxAgeMs: 60000, refreshAfterMs: 15000 })

try {
  const snapshot = await cache.read('sku1')
  console.log(snapshot.value.quantity)
  await cache.refresh('sku1')
  cache.invalidate('sku1')
} finally {
  await cache.close()
}
```

- Keep a long-lived cache per authorization scope. Check access before each operation and include tenant, user, permissions and schema version in keys as appropriate. Values are shared by reference. Return immutable, non-null data.
- All times are milliseconds. Age zero through maxAgeMs is usable. A future timestamp requires reloading. Omit refreshAfterMs or set it to zero to turn off automatic refresh. A background failure retains the prior snapshot within its usable lifetime and increments backgroundFailures. The interval also throttles automatic retries.
- Capacity bounds LRU entries. Pending bounds all loads including queued and detached work. Saturated misses reject with CacheBusy. Reads and manual refreshes for one key share a load. A caller's AbortSignal stops only that caller's wait.
- The loader receives a separate signal with a timeout covering queueing and execution. Honor it promptly. JavaScript cannot forcibly stop a loader that ignores cancellation. Such a loader keeps a slot until it settles and may delay close. Invalidation detaches a load so a late result cannot repopulate the key.
- NestJS manages the cache as a singleton and calls close during module teardown. Separate Node workers do not share entries or coordinate invalidations.

## Optional planning

Create PredictionClient with the local engine port and a private token. Submit a [v1 request](../examples/engine/plan.json) with a decimal string revision. Schedule returned jobs within their UTC windows. The fixture uses historical dates and requires a fixed clock. See the [integration test](../typescript/test/engine.mjs).

Call client.prepare(cache, plan, job, authorized) with a synchronous authorization callback. The SDK checks access and the half-open window before and after one claim. Only an ACCEPTED response for the same job can initiate a refresh. A skipped job returns false. An obsolete claim returns false. Transport failures and invalid plans reject the promise. Stop speculative work on errors. Never automatically retry a claim because it can consume quota even when the reply is lost.

Demand reads do not contact the [Prediction Engine](engine.md). Forecasting and cross-worker admission remain on the JVM. The SDK does not provide durable dispatch, distributed invalidation or a browser runtime.
