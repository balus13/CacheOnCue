"""One bounded cache per event loop and authorization scope."""

import asyncio
import math
import time
from collections import OrderedDict
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Generic, Self, TypeVar

V = TypeVar("V")


class CacheBusy(RuntimeError):
    """The bound on pending source loads was reached."""


class Invalidated(RuntimeError):
    """A result was superseded before the caller could consume it."""


@dataclass(frozen=True, slots=True)
class Snapshot(Generic[V]):
    value: V = field(repr=False)
    verified_at: float


class AsyncCache(Generic[V]):
    def __init__(
        self,
        source: Callable[[str], Awaitable[V]],
        *,
        capacity: int = 1024,
        max_age: float = 345600,
        refresh_after: float | None = None,
        timeout: float = 30,
        concurrency: int = 16,
        pending: int = 1024,
        clock: Callable[[], float] = time.time,
    ) -> None:
        if any(type(n) is not int or n < 1 for n in (capacity, concurrency, pending)):
            raise ValueError("Capacity and load limits must be positive integers")
        if not (0 <= max_age < math.inf and 0 < timeout < math.inf):
            raise ValueError("Invalid age or timeout")
        if refresh_after is not None and not 0 < refresh_after < math.inf:
            raise ValueError("Invalid refresh interval")
        self._source = source
        self._capacity = capacity
        self._max_age = max_age
        self._interval = refresh_after
        self._timeout = timeout
        self._slots = asyncio.Semaphore(concurrency)
        self._pending = pending
        self._clock = clock
        self._closed = False
        self._entries: OrderedDict[str, Snapshot[V]] = OrderedDict()
        self._attempts: dict[str, float] = {}
        self._loads: dict[str, asyncio.Task[Snapshot[V]]] = {}
        self._tasks: set[asyncio.Task[Snapshot[V]]] = set()
        self.background_failures = 0

    def _check(self) -> None:
        if self._closed:
            raise RuntimeError("Cache closed")

    def _start(self, key: str, background: bool = False) -> asyncio.Task[Snapshot[V]]:
        self._check()
        if key in self._loads:
            return self._loads[key]
        if len(self._tasks) >= self._pending:
            raise CacheBusy("Pending key limit reached")

        loop = asyncio.get_running_loop()
        deadline = loop.time() + self._timeout

        async def load() -> Snapshot[V]:
            # Register the task before calling user code, even under eager task factories.
            await asyncio.sleep(0)
            async with asyncio.timeout_at(deadline) as timer:
                async with self._slots:
                    if loop.time() >= deadline:
                        raise TimeoutError("Queue deadline exceeded")
                    value = await self._source(key)
            if timer.expired() or loop.time() >= deadline:
                raise TimeoutError("Source deadline exceeded")
            if value is None:
                raise ValueError("Source returned None")
            if self._closed or self._loads.get(key) is not asyncio.current_task():
                raise Invalidated("Superseded load")
            snapshot = Snapshot(value, self._clock())
            self._entries[key] = snapshot
            self._entries.move_to_end(key)
            self._attempts.pop(key, None)
            if len(self._entries) > self._capacity:
                evicted, _ = self._entries.popitem(last=False)
                self._attempts.pop(evicted, None)
            return snapshot

        def done(task: asyncio.Task[Snapshot[V]]) -> None:
            self._tasks.discard(task)
            current = self._loads.get(key) is task
            if current:
                del self._loads[key]
            # Always retrieve the exception. Count it only if the load still owned the key.
            failed = not task.cancelled() and task.exception() is not None
            if failed and background and current:
                self.background_failures += 1

        task = asyncio.create_task(load())
        self._loads[key] = task
        self._tasks.add(task)
        task.add_done_callback(done)
        return task

    async def read(self, key: str) -> Snapshot[V]:
        self._check()
        snapshot = self._entries.get(key)
        if snapshot is None:
            return await self.refresh(key)
        now = self._clock()
        age = now - snapshot.verified_at
        if not 0 <= age <= self._max_age:
            return await self.refresh(key)
        self._entries.move_to_end(key)
        interval = self._interval
        if interval is None or age < interval:
            return snapshot
        last = self._attempts.get(key, snapshot.verified_at)
        if (
            (now < last or now - last >= interval)
            and key not in self._loads
            and len(self._tasks) < self._pending
        ):
            self._attempts[key] = now
            self._start(key, background=True)
        return snapshot

    async def get(self, key: str) -> V:
        return (await self.read(key)).value

    async def refresh(self, key: str) -> Snapshot[V]:
        return await asyncio.shield(self._start(key))

    def invalidate(self, key: str) -> None:
        self._check()
        self._entries.pop(key, None)
        self._attempts.pop(key, None)
        # Detach in-flight work. A late result must never repopulate this key.
        self._loads.pop(key, None)

    async def aclose(self) -> None:
        self._closed = True
        self._entries.clear()
        self._attempts.clear()
        self._loads.clear()
        tasks = tuple(self._tasks)
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)

    async def __aenter__(self) -> Self:
        self._check()
        return self

    async def __aexit__(self, *_: object) -> None:
        await self.aclose()
