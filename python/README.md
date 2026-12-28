# CacheOnCue for Python 3.11+

Cache snapshots in memory, share concurrent loads for the same key and refresh in the background.
The optional prediction client connects to a separate JVM engine. Local reads work without Java.

```python
import asyncio
from cacheoncue import AsyncCache

async def load(key: str) -> int:
    return {"sku1": 17}[key]

async def main():
    async with AsyncCache(load, capacity=64, max_age=120, refresh_after=30) as cache:
        first = await cache.read("sku1")
        print(first.value, first.verified_at)
        assert await cache.get("sku1") == 17
        await cache.refresh("sku1")
        cache.invalidate("sku1")

asyncio.run(main())
```

Check authorization before each read. Include the tenant, user and permission scope in cache keys.
A cached snapshot can be stale. Invalidate it after a write and use an explicit refresh when needed.

[SDK guide](https://github.com/balus13/CacheOnCue/blob/main/docs/python.md) · [Report a vulnerability](https://github.com/balus13/CacheOnCue/security/advisories/new)
