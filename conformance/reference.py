"""Independent, standard-library implementation of the v1 fixture profile."""

import csv
from collections import defaultdict
from datetime import date, datetime, time, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo

ROOT = Path(__file__).resolve().parent


def rows(name):
    with (ROOT / name).open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream))


def forecast(row):
    zone = ZoneInfo(row["zone"])
    cutoff = datetime.fromisoformat(row["cutoff"].replace("Z", "+00:00"))
    today = cutoff.astimezone(zone).date()
    if row["overdue"] == "true":
        return "OVERDUE"
    payments = [date.fromisoformat(x) for x in row["payments"].split("|")]
    month = today.replace(day=1)
    days = []
    for _ in range(3):
        month = (month - timedelta(days=1)).replace(day=1)
        values = [p.day for p in payments if p.replace(day=1) == month]
        if not values:
            return "INCOMPLETE"
        days.append(min(values))
    if max(days) - min(days) > 7:
        return "IRREGULAR"
    following = (today.replace(day=1) + timedelta(days=32)).replace(day=1)
    target = min(
        today.replace(day=1) + timedelta(days=(sum(days) + 1) // 3 - 1),
        following - timedelta(days=1),
    )
    if target < today:
        return "PAST"
    result = [target.isoformat()]
    for lead, tier in ((3, "BACKING"), (1, "HOT")):
        local = target - timedelta(days=lead)
        start, end = [
            datetime.combine(local, time(h), zone).astimezone(timezone.utc)
            for h in (1, 5)
        ]
        if end > max(cutoff, start):
            result.append(f"{tier}:{int(start.timestamp())}:{int(end.timestamp())}")
    return "|".join(result)


def admission(row, budgets):
    limit, hourly = int(row["total"]), int(row["hourly"])
    keys, counts, limits = budgets.setdefault(
        row["cycle"], (set(), defaultdict(int), (limit, hourly))
    )
    if limits != (limit, hourly):
        raise ValueError("Changing limits within a cycle")
    key, now = row["key"], int(row["now"])
    hour = now // 3600
    if row["profile"] == "DEMAND":
        return "DISABLED"
    if not (0 <= now < 7200 and int(row["due"]) <= now < int(row["deadline"])):
        return "OUTSIDE_WINDOW"
    if key in keys:
        return "DUPLICATE"
    if len(keys) >= limit:
        return "CYCLE_LIMIT"
    if counts[hour] >= hourly:
        return "HOUR_LIMIT"
    keys.add(key)
    counts[hour] += 1
    return "ACCEPTED"


def cache_trace(row, state):
    now = int(row["now"])
    if row["operation"] not in ("REFRESH", "INVALIDATE_READ", "READ"):
        raise ValueError(row["operation"])
    if (
        row["operation"] != "READ"
        or "verified" not in state
        or not 0 <= now - state["verified"] <= 60
    ):
        state["verified"] = now
        state["value"] = state.get("value", 0) + 1
    return str(state["value"])


def verify():
    state = {}
    budgets = {}
    for name, evaluate, size in (
        ("cache.csv", lambda r: cache_trace(r, state), 7),
        ("forecast.csv", forecast, 12),
        ("admission.csv", lambda r: admission(r, budgets), 11),
    ):
        inputs = rows(name)
        if len({row["case"] for row in inputs}) != size or len(inputs) != size:
            raise ValueError(f"Missing or duplicate cases in {name}")
        for row in inputs:
            actual = evaluate(row)
            if actual != row["expected"]:
                raise ValueError(
                    f"{row['case']} expected {row['expected']} got {actual}"
                )
        print(f"PASS Python {name} ({size})")


if __name__ == "__main__":
    verify()
