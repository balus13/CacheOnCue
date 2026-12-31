import asyncio
import csv
from pathlib import Path
from unittest import IsolatedAsyncioTestCase

from cacheoncue import AsyncCache, CacheBusy, Invalidated


class CacheTests(IsolatedAsyncioTestCase):
    async def test_suppressed_cancellation_cannot_commit(self):
        calls = 0

        async def load(key):
            nonlocal calls
            calls += 1
            if calls == 1:
                try:
                    await asyncio.sleep(5)
                except asyncio.CancelledError:
                    return 99
            return 17

        async with AsyncCache(load, timeout=0.03) as cache:
            with self.assertRaises(TimeoutError):
                await cache.get("x")
            self.assertEqual(await cache.get("x"), 17)
            self.assertEqual(calls, 2)

    async def test_automatic_refresh_requires_opt_in(self):
        now = calls = 0

        async def source(key):
            nonlocal calls
            calls += 1
            return calls

        async with AsyncCache(source, clock=lambda: now) as cache:
            await cache.get("a")
            now = 901
            await cache.get("a")
            await asyncio.sleep(0)
            await asyncio.sleep(0)
            self.assertEqual(calls, 1)

    async def test_shared_trace(self):
        calls = 0
        now = 0

        async def fetch(key):
            nonlocal calls
            calls += 1
            return calls

        trace = Path(__file__).resolve().parents[2] / "conformance/cache.csv"
        async with AsyncCache(
            fetch, max_age=60, refresh_after=None, clock=lambda: now
        ) as cache:
            with trace.open() as stream:
                cases = list(csv.DictReader(stream))
            self.assertEqual(
                2048 if cases[0]["case"] == "extended_0" else 7, len(cases)
            )
            for row in cases:
                now = int(row["now"])
                if row["operation"] == "INVALIDATE_READ":
                    cache.invalidate("item")
                if row["operation"] == "REFRESH":
                    result = (await cache.refresh("item")).value
                else:
                    result = await cache.get("item")
                self.assertEqual(int(row["expected"]), result, row["case"])

    async def test_one_load_and_independent_waiters(self):
        calls = []
        ready = asyncio.Event()
        release = asyncio.Event()

        async def source(key):
            calls.append(key)
            ready.set()
            await release.wait()
            return 8

        async with AsyncCache(source, pending=1) as cache:
            clients = [asyncio.create_task(cache.get("a")) for _ in range(32)]
            await ready.wait()
            clients[0].cancel()
            with self.assertRaises(asyncio.CancelledError):
                await clients[0]
            with self.assertRaises(CacheBusy):
                await cache.get("b")
            release.set()
            self.assertEqual([8] * 31, await asyncio.gather(*clients[1:]))
            self.assertEqual(["a"], calls)

    async def test_invalidate_fences_late_result(self):
        started = asyncio.Event()
        finish = asyncio.Event()

        async def source(key):
            if not started.is_set():
                started.set()
                await finish.wait()
                return "old"
            return "new"

        async with AsyncCache(source) as cache:
            late = asyncio.create_task(cache.get("item"))
            await started.wait()
            cache.invalidate("item")
            self.assertEqual("new", await cache.get("item"))
            finish.set()
            with self.assertRaises(Invalidated):
                await late
            self.assertEqual("new", await cache.get("item"))

    async def test_background_failure_is_throttled(self):
        now = 0
        calls = []

        async def source(key):
            calls.append(now)
            if len(calls) == 2:
                raise OSError("temporary")
            return len(calls)

        async with AsyncCache(
            source, clock=lambda: now, refresh_after=10, max_age=60
        ) as cache:
            self.assertEqual(1, await cache.get("a"))
            now = 10
            self.assertEqual(1, await cache.get("a"))
            async with asyncio.timeout(1):
                while not cache.background_failures:
                    await asyncio.sleep(0)
            now = 19
            self.assertEqual(1, await cache.get("a"))
            self.assertEqual(3, (await cache.refresh("a")).value)
            self.assertEqual([0, 10, 19], calls)

    async def test_invalidated_background_load_is_not_a_failure(self):
        for error in (None, OSError("late")):
            now = 0
            calls = 0
            started = asyncio.Event()
            finish = asyncio.Event()

            async def source(key):
                nonlocal calls
                calls += 1
                if calls == 2:
                    started.set()
                    await finish.wait()
                    if error:
                        raise error
                return calls

            async with AsyncCache(
                source, clock=lambda: now, refresh_after=10, max_age=60, pending=1
            ) as cache:
                await cache.get("a")
                now = 10
                await cache.get("a")
                await started.wait()
                cache.invalidate("a")
                finish.set()
                async with asyncio.timeout(1):
                    while cache._tasks:
                        await asyncio.sleep(0)
                self.assertEqual(0, cache.background_failures)
                self.assertEqual(3, await cache.get("a"))

    async def test_lru(self):
        calls = []

        async def source(key):
            calls.append(key)
            return key

        async with AsyncCache(source, capacity=2) as cache:
            for key in "abacb":
                await cache.get(key)
            self.assertEqual(list("abcb"), calls)

    async def test_timeout_and_close(self):
        async def source(key):
            await asyncio.Event().wait()

        async with AsyncCache(source, timeout=0.02) as cache:
            with self.assertRaises(TimeoutError):
                await cache.get("a")
        with self.assertRaises(RuntimeError):
            await cache.read("a")

    async def test_close_joins_loads(self):
        started = asyncio.Event()
        stopped = asyncio.Event()

        async def source(key):
            started.set()
            try:
                await asyncio.Event().wait()
            finally:
                stopped.set()

        cache = AsyncCache(source)
        waiting = asyncio.create_task(cache.get("a"))
        await started.wait()
        await cache.aclose()
        self.assertTrue(stopped.is_set())
        with self.assertRaises(asyncio.CancelledError):
            await waiting

    async def test_failed_load_can_retry(self):
        calls = []

        async def source(key):
            calls.append(key)
            if len(calls) == 1:
                raise OSError("offline")
            return "available"

        async with AsyncCache(source) as cache:
            with self.assertRaises(OSError):
                await cache.get("sku1")
            self.assertEqual("available", await cache.get("sku1"))
