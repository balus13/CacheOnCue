import asyncio
import time
from cacheoncue import AsyncCache

async def measure(workers):
    calls = 0
    async def source(key):
        nonlocal calls
        calls += 1
        await asyncio.sleep(.002)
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
        print('LOAD Python', workers, calls, elapsed, *(samples[len(samples)*p//100-1] for p in (50,95,99)))

for n in (1,8,32,64):
    asyncio.run(measure(n))
