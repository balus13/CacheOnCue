"""Validate a complete stack run, including every recovery."""
import csv
import os
import itertools
from pathlib import Path

with Path("build/stack.csv").open() as stream:
    rows = list(csv.DictReader(stream))
cycles = int(os.getenv("CACHEONCUE_SOAK_CYCLES", "5"))
if not 1 <= cycles <= 2160 or not __debug__:
    raise ValueError("Invalid cycles or disabled validation")
expected = list(itertools.product(("0s", "250ms"), range(cycles), ("healthy", "outage", "recovered"), (30, 120)))
assert len(rows) == len(expected)
for row, (reuse, cycle, phase, rate) in zip(rows, expected):
    assert (row["reuse"], row["phase"], int(row["rps"])) == (reuse, phase, rate)
    assert int(row["offered"]) == rate * 10
    assert all(int(row[k]) == 0 for k in ("timeouts", "errors", "source"))
    assert int(row["backing" if phase == "outage" else "hot"]) == rate * 10
for phase in ("healthy", "outage", "recovered"):
    group = [r for r in rows if r["phase"] == phase]
    print("SOAK", phase, sum(int(r["offered"]) for r in group),
          "max interval p99 ms", max(float(r["scheduled_p99_ms"]) for r in group))
