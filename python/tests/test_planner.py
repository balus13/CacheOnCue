import json
from pathlib import Path
from unittest import IsolatedAsyncioTestCase
from unittest.mock import AsyncMock, Mock, patch

from cacheoncue import AsyncCache, EngineError, PredictionClient


class ClientTests(IsolatedAsyncioTestCase):
    def setUp(self):
        root = Path(__file__).resolve().parents[2]
        self.request = json.loads((root / "examples/engine/plan.json").read_text())
        self.client = PredictionClient(1234, "x" * 32, clock=lambda: 1715731201)
        self.job = {
            "key": "sku1",
            "tier": "HOT",
            "due": "2024-05-15T00:00:00Z",
            "deadline": "2024-05-15T00:05:00Z",
        }
        self.reply = {
            "scope": self.request["scope"],
            "profile": "ECONOMY",
            "reason": "SELECTED",
            "jobs": [self.job],
        }

    async def test_unavailable_engine_does_not_disable_demand(self):
        source = AsyncMock(return_value=1)
        with patch("cacheoncue.planner.HTTPConnection") as connection:
            connection.return_value.request.side_effect = ConnectionRefusedError
            self.assertIsNone(await self.client.plan(self.request))
            async with AsyncCache(source) as cache:
                self.assertEqual(1, await cache.get("sku1"))
                self.assertEqual(1, (await cache.refresh("sku1")).value)
            self.assertEqual(1, connection.call_count)

    async def test_malformed_plan(self):
        for changes in (
            {"scope": {}},
            {"profile": "DEMAND"},
            {"jobs": [self.job, self.job]},
            {"jobs": [dict(self.job, key="other")]},
            {"jobs": [dict(self.job, due="bad")]},
        ):
            with patch.object(self.client, "_post", return_value=self.reply | changes):
                with self.assertRaises(EngineError):
                    await self.client.plan(self.request)

    async def test_claim_rechecks_access_and_job(self):
        source = AsyncMock(return_value=2)
        with patch.object(self.client, "_post", return_value=self.reply) as post:
            plan = await self.client.plan(self.request)
            async with AsyncCache(source) as cache:
                post.return_value = {"admission": "ACCEPTED", "job": self.job}
                allowed = Mock(side_effect=[True, False])
                self.assertFalse(
                    await self.client.prepare(
                        cache, plan, plan.jobs[0], authorized=allowed
                    )
                )
                post.return_value = {
                    "admission": "ACCEPTED",
                    "job": dict(self.job, key="other"),
                }
                self.assertFalse(
                    await self.client.prepare(
                        cache, plan, plan.jobs[0], authorized=lambda _: True
                    )
                )
                source.assert_not_awaited()

    async def test_expired_job_skips_network(self):
        client = PredictionClient(1234, "x" * 32, clock=lambda: 1715731500)
        with patch.object(client, "_post", return_value=self.reply) as post:
            plan = await client.plan(self.request)
            async with AsyncCache(AsyncMock()) as cache:
                self.assertFalse(
                    await client.prepare(
                        cache, plan, plan.jobs[0], authorized=lambda _: True
                    )
                )
            self.assertEqual(1, post.await_count)
