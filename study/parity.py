"""Generate a supplemental single-key oracle without changing the v1 fixtures."""

import csv
import random
import sys

if sys.argv[1:] not in ([], ["boundary"]):
    raise SystemExit("Expected optional boundary argument")
boundary = bool(sys.argv[1:])
rng = random.Random(221)
writer = csv.writer(sys.stdout, lineterminator="\n")
writer.writerow(("case", "now", "operation", "expected"))
now = calls = 0
verified = None
# Each block starts with a fresh value. Hit exactly at maxAge, reload
# just beyond it, then roll back and force an invalidation at equal time.
edges = (
    (0, "REFRESH"),
    (0, "READ"),
    (59, "READ"),
    (60, "READ"),
    (61, "READ"),
    (60, "READ"),
    (60, "INVALIDATE_READ"),
    (120, "READ"),
)
for i in range(2048):
    now += rng.choice((-61, -1, 0, 1, 30, 59, 60, 61, 3600))
    op = rng.choice(("READ",) * 8 + ("REFRESH", "INVALIDATE_READ"))
    if boundary:
        offset, op = edges[i % len(edges)]
        now = 1000 + (i // len(edges)) * 120 + offset
    if op != "READ" or verified is None or now < verified or now > verified + 60:
        calls += 1
        verified = now
    writer.writerow((f"extended_{i}", now, op, calls))
