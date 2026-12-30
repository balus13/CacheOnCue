# CacheOnCue for Python 3.0.0

Use Python 3.11 or later with asyncio. The base wheel uses only the standard library. It provides a bounded local cache and an optional HTTP client for the [JVM Prediction Engine](engine.md). Local reads, refresh and invalidation run without Java. Python does not implement the JVM adaptive model, gRPC transport, Redis or PostgreSQL adapters.

## Install from [PyPI](https://pypi.org/project/cacheoncue/3.0.0/)

In a virtual environment, run `python -m pip install cacheoncue==3.0.0`. Continue with [Read a snapshot](#read-a-snapshot).

## Build locally

From the repository root on Linux or macOS, use a fresh virtual environment.

```sh
python3 -m venv .venv
source .venv/bin/activate
python -m pip install build
python -m build --wheel --outdir build/python python
python -m pip install build/python/cacheoncue-3.0.0-py3-none-any.whl
```

The optional examples install additional dependencies.

## Read a snapshot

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

Use one cache per event loop and authorization scope. Check authorization before every read. Include tenant, user, permissions and schema version in the key where applicable. Return immutable, non-null values. Keep blocking work off the event loop. The SDK does not copy mutable values.

- Ages, deadlines for source calls and the clock use seconds. verified_at is a Unix timestamp with the default clock. READ accepts ages from zero through max_age inclusive. A future snapshot or a missed deadline requires a load.
- At refresh_after, a hit can return immediately while a background load runs. Set refresh_after to None to disable this. A failed background load retains the previous snapshot within its age limit and increments background_failures. The interval also throttles automatic retries. A manual refresh bypasses the interval and shares an existing load.
- The cache stores up to capacity keys using least-recently-used eviction. concurrency controls simultaneous source calls and pending bounds outstanding loads, including work waiting for a slot. Saturation raises CacheBusy on a miss. The timeout includes the queue wait and requires a cancellation-aware source.
- Cancelling a single waiter leaves shared work running. Invalidation detaches the pending load. A detached completion raises Invalidated and cannot restore the old snapshot. Closing cancels outstanding tasks. Caches in separate processes do not coordinate invalidation.

## Prepare on a worker

Give a trusted controller the complete [ProtoJSON input](../examples/engine/plan.json) for a single domain, source and cycle. The revision is a decimal string. Replace the historical fixture with current synthetic inputs to schedule new work. Never send cached values. Only the controller should replace plans.

```python
import os
from cacheoncue import PredictionClient

async def schedule(request, cache, enqueue, authorized):
    client = PredictionClient(8088, os.environ["CACHEONCUE_TOKEN"], timeout=3)
    plan = await client.plan(request)
    if plan is None:
        return
    for job in plan.jobs:
        async def run(job=job):
            return await client.prepare(cache, plan, job, authorized=authorized)
        enqueue(job.due, run)
```

The application supplies enqueue, which calls the async callback at the given UTC instant, and authorized, a synchronous function returning True only for keys still eligible for this worker. Recheck access inside the source before reading protected data. The worker verifies the local window and permissions before and after the claim. Only a matching ACCEPTED job can trigger refresh. The SDK never retries a claim automatically.

An unavailable planner, timeout or obsolete revision yields None for plan or False for prepare. Invalid credentials, malformed replies and rejected inputs raise EngineError. Source failures propagate after admission and still consume capacity. Stop speculative work on errors and retain independent demand reads. The client only connects to 127.0.0.1. Read the [operational limits](engine.md#operational-limits) before restarting an engine.

## Run the examples

```sh
python -m pip install 'build/python/cacheoncue-3.0.0-py3-none-any.whl[examples,notebook]'
python -m unittest discover -s python/tests -v
python scripts/run_notebook.py
./gradlew :cacheoncue-engine:verifyPython
python -m uvicorn examples.python.inventory:app --host 127.0.0.1 --port 8000
```

The [notebook](../examples/python/cacheoncue.ipynb) demonstrates shared reads, age limits, refresh and invalidation with virtual time. It runs from examples/python. The Gradle task needs a full JDK 17 or 21 and the active virtual environment. It starts a real engine with a fixed test clock inside the synthetic job window. The test uses the installed Python package.

The [FastAPI application](../examples/python/inventory.py) uses application lifespan to own a single cache. It is an unauthenticated local demo with synthetic inventory, unsuitable for sensitive data. Try the following from another terminal.

```sh
curl http://127.0.0.1:8000/inventory/sku1
curl http://127.0.0.1:8000/inventory/sku1
curl 'http://127.0.0.1:8000/inventory/sku1?refresh=true'
curl -X DELETE http://127.0.0.1:8000/inventory/sku1
curl http://127.0.0.1:8000/inventory/sku1
```

With one worker and the requests issued within 30 seconds, the four GET responses carry generations 1, 1, 2 and 3. DELETE returns 204.
