"""Verify saved P6 aggregates without importing the simulator or NumPy."""

import csv
import math
from pathlib import Path
from statistics import fmean

ROOT = Path(__file__).resolve().parents[1] / "research"
METRICS = "score fast stale sync prep verify total worst_cohort".split()
GROUPS = {
    (r, m)
    for r in ("stable", "outage", "drift")
    for m in ("OPEN", "EMPIRICAL", "WILSON", "STRICT", "SINGLE")
}


def read(name):
    with (ROOT / name).open(encoding="utf-8", newline="") as source:
        yield from csv.DictReader(source)


def check(observed, expected, label):
    if not math.isfinite(observed) or abs(observed - expected) > 1e-8:
        raise SystemExit(f"{label} expected {expected}, found {observed}")


def main():
    groups = {key: {} for key in GROUPS}
    for row in read("results.csv"):
        key = row["regime"], row["mode"]
        seed = int(row["seed"])
        if key not in groups or seed in groups[key] or seed not in range(601, 631):
            raise SystemExit(f"Unexpected or duplicate observation {key} {seed}")
        values = {k: float(row[k]) for k in METRICS}
        groups[key][seed] = values
        label = f"{key} seed {seed}"
        check(values["sync"] + values["verify"], 84, label + " reads")
        check(values["total"], 84 + values["prep"], label + " calls")
        cost = (4 * (values["prep"] + values["sync"]) + 2 * values["verify"]) / 84
        check(
            values["score"],
            values["fast"] - 2 * values["stale"] - cost,
            label + " score",
        )

    seen = set()
    for row in read("summary.csv"):
        key = row["regime"], row["mode"]
        if key in seen or key not in groups or len(groups[key]) != 30:
            raise SystemExit(f"Unexpected, repeated or incomplete group {key}")
        seen.add(key)
        rows = groups[key].values()
        for k in METRICS:
            check(float(row[k]), fmean(r[k] for r in rows), f"{key} {k}")
        check(
            int(row["seeds_above_2pct"]),
            sum(r["stale"] > 2 for r in rows),
            f"{key} trials over 2%",
        )
    if seen != GROUPS:
        raise SystemExit(f"Missing summaries {GROUPS - seen}")
    print("PASS 450 observations and 15 summaries across 30 paired seeds")


if __name__ == "__main__":
    main()
