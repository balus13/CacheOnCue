"""ProtoJSON client for a single trusted loopback Prediction Engine."""

import asyncio
import json
import re
import time
from collections.abc import Callable
from dataclasses import asdict, dataclass, field
from datetime import datetime
from http.client import HTTPConnection, HTTPException
from typing import Any, TypeVar

from .cache import AsyncCache

V = TypeVar("V")
_LIMIT = 1_048_576


class EngineError(RuntimeError):
    """Configuration, authorization, request or response error."""


@dataclass(frozen=True, slots=True)
class Scope:
    domain: str
    source: str
    cycle: str
    revision: str
    cutoff: str
    version: str = "v1"


@dataclass(frozen=True, slots=True)
class Job:
    key: str = field(repr=False)
    tier: str
    due: str
    deadline: str

    def window(self) -> tuple[float, float]:
        pattern = r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,3})?Z"
        if not all(re.fullmatch(pattern, ts) for ts in (self.due, self.deadline)):
            raise ValueError("Expected UTC instants")
        return (
            datetime.fromisoformat(self.due).timestamp(),
            datetime.fromisoformat(self.deadline).timestamp(),
        )


@dataclass(frozen=True, slots=True)
class Plan:
    scope: Scope
    profile: str
    reason: str
    jobs: tuple[Job, ...]


class PredictionClient:
    """Only background work calls the engine. Never retries a claim."""

    def __init__(
        self,
        port: int,
        token: str,
        *,
        timeout: float = 3,
        clock: Callable[[], float] = time.time,
    ) -> None:
        if not 1 <= port <= 65535 or not 0 < timeout <= 60:
            raise ValueError("Invalid port or timeout")
        if not re.fullmatch(r"[A-Za-z0-9._~-]{32,256}", token):
            raise ValueError("Invalid engine token")
        self._port = port
        self._token = token
        self._timeout = timeout
        self._clock = clock

    def _send(self, operation: str, data: bytes) -> dict[str, Any] | None:
        connection = HTTPConnection("127.0.0.1", self._port, timeout=self._timeout)
        try:
            connection.request(
                "POST",
                "/v1/" + operation,
                data,
                {
                    "Content-Type": "application/json",
                    "Authorization": "Bearer " + self._token,
                },
            )
            with connection.getresponse() as response:
                if response.status in (408, 409, 429) or response.status >= 500:
                    return None
                if response.status != 200:
                    raise EngineError(
                        f"Engine rejected {operation} (HTTP {response.status})"
                    )
                raw = response.read(_LIMIT + 1)
                if len(raw) > _LIMIT:
                    raise EngineError("Engine response exceeds size limit")
                result = json.loads(raw)
                if not isinstance(result, dict):
                    raise EngineError("Invalid engine response")
                return result
        except (OSError, HTTPException):
            return None
        except (ValueError, RecursionError):
            raise EngineError("Invalid engine JSON") from None
        finally:
            connection.close()

    async def _post(self, operation: str, data: bytes) -> dict[str, Any] | None:
        if len(data) > _LIMIT:
            raise ValueError("Engine request exceeds size limit")
        try:
            async with asyncio.timeout(self._timeout):
                return await asyncio.to_thread(self._send, operation, data)
        except TimeoutError:
            return None

    async def plan(self, request: dict[str, Any]) -> Plan | None:
        """Submit a complete v1 ProtoJSON document with a string revision."""
        data = json.dumps(request, allow_nan=False).encode()
        scope = Scope(**request["scope"])
        allowed = {candidate["key"] for candidate in request["candidates"]}
        if scope.version != "v1" or not isinstance(scope.revision, str):
            raise ValueError("Expected a v1 scope with a decimal string revision")
        reply = await self._post("plan", data)
        if reply is None:
            return None
        try:
            if reply["scope"] != asdict(scope):
                raise ValueError
            jobs = tuple(Job(**row) for row in reply.get("jobs", []))
            if len({job.key for job in jobs}) != len(jobs):
                raise ValueError
            for job in jobs:
                start, end = job.window()
                if job.key not in allowed or job.tier != "HOT" or start >= end:
                    raise ValueError
            profile = reply["profile"]
            if profile not in ("DEMAND", "ECONOMY", "COVERAGE") or (
                profile == "DEMAND" and jobs
            ):
                raise ValueError
            return Plan(scope, profile, reply["reason"], jobs)
        except (KeyError, TypeError, ValueError, AttributeError, OverflowError):
            raise EngineError("Invalid or mismatched plan") from None

    async def prepare(
        self,
        cache: AsyncCache[V],
        plan: Plan,
        job: Job,
        *,
        authorized: Callable[[str], bool],
    ) -> bool:
        """Claim immediately before local execution and recheck host authorization."""
        if (
            job not in plan.jobs
            or job.tier != "HOT"
            or plan.profile not in ("ECONOMY", "COVERAGE")
        ):
            raise ValueError("Job does not belong to an active plan")
        start, end = job.window()
        if not start <= self._clock() < end or authorized(job.key) is not True:
            return False
        data = json.dumps({"scope": asdict(plan.scope), "key": job.key}).encode()
        reply = await self._post("claim", data)
        if (
            not reply
            or reply.get("admission") != "ACCEPTED"
            or reply.get("job") != asdict(job)
        ):
            return False
        if not start <= self._clock() < end or authorized(job.key) is not True:
            return False
        await cache.refresh(job.key)
        return True
