"""Validate a complete stack run, including every recovery."""

import csv
import latency
import os
import itertools
import math
from pathlib import Path

with Path("build/stack.csv").open() as stream:
    rows = list(csv.DictReader(stream))
cycles = int(os.getenv("CACHEONCUE_SOAK_CYCLES", "5"))
if not 1 <= cycles <= 2160 or not __debug__:
    raise ValueError("Invalid cycles or disabled validation")
expected = list(
    itertools.product(
        ("0s", "250ms"), range(cycles), ("healthy", "outage", "recovered"), (30, 120)
    )
)
assert len(rows) == len(expected)
for index, (row, (reuse, cycle, phase, rate)) in enumerate(zip(rows, expected), 1):
    assert None not in row and None not in row.values(), index
    timings = ("dispatch_p99_ms", "worker_p99_ms", "http_p99_ms")
    if any(k in row for k in (*timings, "reads")):
        assert int(row["reads"]) == rate * 10, index
        for key in timings:
            limit = "scheduled_p99_ms" if key == "http_p99_ms" else "queue_p99_ms"
            assert 0 <= float(row[key]) <= float(row[limit]), (index, key)
    assert (row["reuse"], row["phase"], int(row["rps"])) == (reuse, phase, rate)
    assert int(row["offered"]) == rate * 10
    assert all(int(row[k]) == 0 for k in ("timeouts", "errors", "source"))
    assert int(row["backing" if phase == "outage" else "hot"]) == rate * 10
    assert int(row["hot" if phase == "outage" else "backing"]) == 0
    assert 0 <= int(row["reused"]) <= (0 if reuse == "0s" else rate * 10)
    for key in ("seconds", "queue_p99_ms", "scheduled_p99_ms"):
        assert math.isfinite(float(row[key])) and float(row[key]) >= 0
    assert float(row["seconds"]) >= 9.9
    assert float(row["queue_p99_ms"]) <= float(row["scheduled_p99_ms"])
    # Older runs have only the aggregate error count.
    detailed = ("changed", "invalid_json", "http_status", "transport")
    if any(k in row for k in detailed):
        assert all(int(row[k]) == 0 for k in detailed)
latency.summarize(rows)
for phase in ("healthy", "outage", "recovered"):
    group = [r for r in rows if r["phase"] == phase]
    print(
        "SOAK",
        phase,
        sum(int(r["offered"]) for r in group),
        "max interval p99 ms",
        max(float(r["scheduled_p99_ms"]) for r in group),
    )
