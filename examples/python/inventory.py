"""Local FastAPI demo with synthetic, public inventory identifiers."""

import asyncio
from contextlib import asynccontextmanager
from typing import Annotated

from fastapi import FastAPI, HTTPException, Path, Request, Response
from fastapi.responses import JSONResponse

from cacheoncue import AsyncCache, CacheBusy, Invalidated


@asynccontextmanager
async def lifespan(app: FastAPI):
    calls: dict[str, int] = {}

    async def lookup(key: str) -> int:
        await asyncio.sleep(0.01)
        calls[key] = calls.get(key, 0) + 1
        return calls[key]

    async with AsyncCache(lookup, capacity=64, max_age=120, refresh_after=30) as cache:
        app.state.cache = cache
        yield


app = FastAPI(lifespan=lifespan)
Sku = Annotated[str, Path(pattern=r"^sku[0-9]{1,3}$")]


@app.exception_handler(CacheBusy)
@app.exception_handler(TimeoutError)
async def unavailable(request: Request, exc: Exception):
    return JSONResponse({"detail": "Source unavailable"}, status_code=503)


@app.get("/inventory/{sku}")
async def inventory(sku: Sku, request: Request, refresh: bool = False):
    cache: AsyncCache[int] = request.app.state.cache
    try:
        item = await (cache.refresh(sku) if refresh else cache.read(sku))
    except Invalidated as exc:
        raise HTTPException(409, "Snapshot invalidated") from exc
    return {"sku": sku, "generation": item.value, "verified_at": item.verified_at}


@app.delete("/inventory/{sku}", status_code=204)
async def invalidate(sku: Sku, request: Request):
    request.app.state.cache.invalidate(sku)
    return Response(status_code=204)
