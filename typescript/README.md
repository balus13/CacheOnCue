# CacheOnCue for Node.js 22+ with ESM

Cache snapshots in memory, share concurrent loads for the same key and refresh in the background.
The optional prediction client connects to a separate JVM engine. Local reads work without Java.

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

Check authorization before each read. Include the tenant, user and permission scope in cache keys.
A cached snapshot can be stale. Invalidate it after a write and use an explicit refresh when needed.

[SDK guide](https://github.com/balus13/CacheOnCue/blob/main/docs/typescript.md) · [Report a vulnerability](https://github.com/balus13/CacheOnCue/security/advisories/new)
