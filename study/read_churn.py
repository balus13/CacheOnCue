"""Local microbenchmark. Separate GC samples from timed blocks. Not a service SLO."""

import asyncio
import gc
import time
import tracemalloc
from cacheoncue import AsyncCache


async def main():
    calls = 0

    async def source(key):
        nonlocal calls
        calls += 1
        return (key, bytearray(4096))

    tracemalloc.start()
    print("batch,reads,origin,elapsed_ms,retained_bytes")
    async with AsyncCache(
        source, capacity=128, max_age=3600, refresh_after=None
    ) as cache:
        for batch in range(12):
            before = calls
            start = time.perf_counter_ns()
            for i in range(100000):
                key = str(i % 128)
                # Rotate the invalidated key every thousand reads.
                if i % 1000 == 0:
                    cache.invalidate(str((i // 1000 + batch * 100) % 128))
                if (await cache.get(key))[0] != key:
                    raise AssertionError("Misrouted response")
            elapsed = (time.perf_counter_ns() - start) / 1e6
            await asyncio.sleep(0)
            gc.collect()
            if calls - before != (227 if batch == 0 else 100):
                raise AssertionError("Unexpected demand load count")
            print(
                batch,
                100000,
                calls - before,
                round(elapsed, 2),
                tracemalloc.get_traced_memory()[0],
                sep=",",
                flush=True,
            )
    tracemalloc.stop()


if __name__ == "__main__":
    asyncio.run(main())
