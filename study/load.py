import asyncio
import time
from cacheoncue import AsyncCache

import os


async def retention():
    import tracemalloc
    import gc

    async def source(key):
        return bytearray(16384)

    tracemalloc.start()
    async with AsyncCache(source, capacity=32) as cache:
        for batch in range(6):
            for i in range(1024):
                key = f"{batch}-{i}"
                if len(await cache.get(key)) != 16384:
                    raise ValueError(key)
                if i % 4 == 0:
                    cache.invalidate(key)
            await asyncio.sleep(0)
            gc.collect()
            print("HEAP Python", batch, tracemalloc.get_traced_memory()[0])
    tracemalloc.stop()


if os.getenv("RETENTION") == "yes":
    asyncio.run(retention())
    raise SystemExit()


async def shared():
    calls = 0

    async def source(key):
        nonlocal calls
        calls += 1
        if calls == 1:
            raise ConnectionError()
        await asyncio.sleep(0.005)
        return calls

    async with AsyncCache(source, max_age=60, refresh_after=None) as cache:
        try:
            await cache.get("x")
        except ConnectionError:
            pass
        else:
            raise AssertionError("missing error")
        for g in range(2, 22):
            if g > 2:
                cache.invalidate("x")
            values = await asyncio.gather(*(cache.get("x") for _ in range(128)))
            if values != [g] * 128 or calls != g:
                raise AssertionError(g)
    print("SHARED Python 21")


if os.getenv("SHARED_TEST") == "yes":
    asyncio.run(shared())
    raise SystemExit()


async def measure(workers):
    calls = 0

    async def source(key):
        nonlocal calls
        calls += 1
        await asyncio.sleep(0.002)
        return key

    async with AsyncCache(source, max_age=60, refresh_after=None) as cache:
        samples = []

        async def worker(key):
            for i in range(500):
                start = time.perf_counter_ns()
                if i % 10 == 0:
                    cache.invalidate(key)
                assert await cache.get(key) == key
                samples.append(time.perf_counter_ns() - start)

        start = time.perf_counter_ns()
        await asyncio.gather(*(worker(str(i)) for i in range(workers)))
        elapsed = time.perf_counter_ns() - start
        samples.sort()
        assert calls == workers * 50
        print(
            "LOAD Python",
            workers,
            calls,
            elapsed,
            *(samples[len(samples) * p // 100 - 1] for p in (50, 95, 99)),
        )


levels = (128, 256, 512, 1024) if os.getenv("WIDE") == "yes" else (1, 8, 32, 64)
for n in levels:
    asyncio.run(measure(n))
