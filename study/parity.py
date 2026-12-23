"""Generate a supplemental single-key oracle without changing the v1 fixtures."""
import csv
import random
import sys

rng = random.Random(221)
writer = csv.writer(sys.stdout, lineterminator="\n")
writer.writerow(("case", "now", "operation", "expected"))
now = calls = 0
verified = None
for i in range(2048):
    now += rng.choice((-61, -1, 0, 1, 30, 59, 60, 61, 3600))
    op = rng.choice(("READ",) * 8 + ("REFRESH", "INVALIDATE_READ"))
    if op != "READ" or verified is None or now < verified or now > verified + 60:
        calls += 1
        verified = now
    writer.writerow((f"extended_{i}", now, op, calls))
