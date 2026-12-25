"""Run from :cacheoncue-engine:verifyPython against the installed SDK wheel."""

import asyncio
from datetime import datetime
import json
import os
from pathlib import Path
import sys

from cacheoncue import AsyncCache, PredictionClient


async def main():
    request = json.loads(Path("examples/engine/plan.json").read_text())
    now = datetime.fromisoformat("2024-05-15T00:00:01Z").timestamp()
    client = PredictionClient(
        int(sys.argv[1]), os.environ["CACHEONCUE_TOKEN"], clock=lambda: now
    )
    calls = []

    async def source(key):
        calls.append(key)
        return 17

    async with AsyncCache(source, clock=lambda: now) as cache:
        plan = await client.plan(request)
        assert plan and plan.profile == "ECONOMY" and len(plan.jobs) == 1
        job = plan.jobs[0]
        assert not await client.prepare(cache, plan, job, authorized=lambda key: False)
        assert await client.prepare(
            cache, plan, job, authorized=lambda key: key == "sku1"
        )
        if os.getenv("CACHEONCUE_TRACE_ADMISSION") == "1":
            Path("build/admitted.txt").write_text(job.key)
        assert not await client.prepare(cache, plan, job, authorized=lambda key: True)
        assert await cache.get("sku1") == 17 and calls == ["sku1"]
        request["offline"] = True
        assert await client.plan(request) is None
        request["scope"]["revision"] = "2"
        replacement = await client.plan(request)
        assert replacement and replacement.profile == "DEMAND" and not replacement.jobs
        assert not await client.prepare(cache, plan, job, authorized=lambda key: True)
        assert await cache.refresh("sku1") and len(calls) == 2
    print(
        "PASS installed Python client, JVM admission, local hit and revision replacement"
    )


if __name__ == "__main__":
    asyncio.run(main())
