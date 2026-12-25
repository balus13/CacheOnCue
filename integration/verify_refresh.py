"""Validate the entire accelerated refresh log, including interrupted runs."""

import csv
import math
import os
from pathlib import Path
import sys

FIELDS = "cycle phase reads first last total_calls hot backing p99_ms".split()


def verify(path, cycles):
    if not 1 <= cycles <= 2880:
        raise ValueError("Bad cycle count")
    with path.open() as stream:
        rows = csv.DictReader(stream)
        if rows.fieldnames != FIELDS:
            raise ValueError("Unexpected refresh columns")
        data = list(rows)
    if len(data) != 3 * cycles:
        raise ValueError(f"Expected {3 * cycles} phases, got {len(data)}")
    previous = calls = 1
    peak = 0.0
    for index, row in enumerate(data):
        phase = ("healthy", "outage", "recovered")[index % 3]
        if (int(row["cycle"]), row["phase"]) != (index // 3 + 1, phase):
            raise ValueError(f"Out of order at phase {index + 1}")
        reads, first, last, total, hot, backing = (
            int(row[key]) for key in FIELDS[2:-1]
        )
        latency = float(row["p99_ms"])
        if (
            None in row
            or reads != 600
            or min(hot, backing) < 0
            or hot + backing != reads
            or (hot == 0) != (phase == "outage")
            or not math.isfinite(latency)
            or latency < 0
        ):
            raise ValueError(f"Bad traffic or latency at phase {index + 1}")
        if not (
            previous <= first <= last <= total <= last + 1
            and last - previous >= 2
            and total >= calls
        ):
            raise ValueError(f"Bad revision at phase {index + 1}")
        previous, calls, peak = last, total, max(latency, peak)
    return len(data) * 600, calls, peak


if __name__ == "__main__":
    path = Path(sys.argv[1] if len(sys.argv) > 1 else "build/refresh.csv")
    values = verify(path, int(os.getenv("CACHEONCUE_REFRESH_CYCLES", "1")))
    print("PASS refresh reads=%d source_calls=%d peak_interval_p99_ms=%.3f" % values)
