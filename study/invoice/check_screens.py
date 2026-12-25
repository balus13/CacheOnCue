"""Check pairing and summarize the archived screen replay using the standard library."""

import csv
from pathlib import Path
from itertools import product
from collections import defaultdict


def report(path):
    with path.open() as f:
        data = list(csv.DictReader(f))
    cases = ("stable", "mixed", "season")
    policies = ("classic", "calendar", "adaptive", "expiry")
    widths = (1, 3, 7)
    expected = set(
        product(cases, (300001, 400001, 500001), (8, 9, 10), widths, policies)
    )
    rows = {}
    for row in data:
        key = (
            row["case"],
            int(row["seed"]),
            int(row["month"]),
            int(row["sources"]),
            row["policy"],
        )
        if key in rows:
            raise ValueError(("Duplicate", key))
        rows[key] = tuple(
            int(row[k])
            for k in "opens snapshots fresh irregular irregular_hits prep reads".split()
        )
    if rows.keys() != expected:
        raise ValueError("Missing or unexpected paired cases")
    totals = defaultdict(lambda: [0] * 7)
    for (case, seed, month, width, p), counts in rows.items():
        n, hits, fresh, irregular, shown, jobs, reads = counts
        control = rows[case, seed, month, 1, "classic"]
        if (n, irregular, jobs) != (control[0], control[3], 210000):
            raise ValueError("Unequal budget or cohort")
        if not (
            0 <= shown <= irregular <= n <= 100000
            and shown <= hits <= n
            and 0 <= hits - shown <= n - irregular
            and 0 <= fresh <= n
            and 0 <= reads <= 7 * n
        ):
            raise ValueError("Invalid count")
        prev = rows[case, seed, month, {1: 1, 3: 1, 7: 3}[width], p]
        if hits > prev[1] or fresh > prev[2] or shown > prev[4] or reads != prev[6]:
            raise ValueError("Inconsistent projection")
        group = totals[case, width, p]
        for i, value in enumerate(counts):
            group[i] += value
    print(
        "case,sources,policy,opens,snapshot_pct,fresh_pct,irregular_pct,source_calls_all_seven"
    )
    for k in product(cases, widths, policies):
        n, hits, fresh, irregular, shown, jobs, reads = totals[k]
        print(
            *k,
            n,
            f"{100 * hits / n:.4f}",
            f"{100 * fresh / n:.4f}",
            f"{100 * shown / irregular:.4f}",
            jobs + reads,
            sep=",",
        )


if __name__ == "__main__":
    report(Path(__file__).with_name("screens.csv"))
