import asyncio
from unittest import IsolatedAsyncioTestCase

import httpx

from examples.python.inventory import app


class ExampleTests(IsolatedAsyncioTestCase):
    async def test_inventory(self):
        async with app.router.lifespan_context(app):
            async with httpx.AsyncClient(
                transport=httpx.ASGITransport(app=app), base_url="http://test"
            ) as client:
                path = "/inventory/sku1"
                reads = await asyncio.gather(*(client.get(path) for _ in range(12)))
                self.assertEqual([1] * 12, [r.json()["generation"] for r in reads])
                self.assertEqual(
                    2, (await client.get(path + "?refresh=true")).json()["generation"]
                )
                self.assertEqual(204, (await client.delete(path)).status_code)
                self.assertEqual(3, (await client.get(path)).json()["generation"])
                self.assertEqual(422, (await client.get("/inventory/bad")).status_code)
        with self.assertRaises(RuntimeError):
            await app.state.cache.get("sku1")
