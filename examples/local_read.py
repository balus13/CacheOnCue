"""One source call for two local reads."""

import asyncio
from cacheoncue import AsyncCache


async def main():
    calls = 0

    async def load(key: str) -> int:
        nonlocal calls
        calls += 1
        return {"demo:owner:v1:sku1": 17}[key]

    async with AsyncCache(load, capacity=64, max_age=120) as cache:
        key = "demo:owner:v1:sku1"
        first = await cache.get(key)
        second = await cache.get(key)
        assert first == second == 17 and calls == 1
        print("PASS two reads, one source call")
        cache.invalidate(key)
        assert await cache.get(key) == 17 and calls == 2


if __name__ == "__main__":
    asyncio.run(main())
