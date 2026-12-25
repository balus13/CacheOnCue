"""Pair RC38 timing and ordering changes with the frozen RC37 incumbent by month and order."""

import csv
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent
TARGET = ROOT / "personal.csv"
HEADER = "dataset seed month moves gained lost swaps added_hits removed_hits".split()


def require(ok, key):
    if not ok:
        raise ValueError(f"Invalid personal timing pair {key}")


def main(logs):
    baseline = {}
    with (ROOT / "gate.csv").open() as source:
        for row in csv.DictReader(source):
            key = row["dataset"], int(row["seed"]), row["month"]
            require(key not in baseline, key)
            baseline[key] = int(row["loads"]), int(row["regular"])
    require(len(baseline) == 17 * 20 * 6, "incumbent")
    changes = {}
    if logs:
        for dataset in sorted({k[0] for k in baseline}):
            for line in (logs / f"{dataset}.out").read_text().splitlines():
                if not line.startswith(("LOCAL ", "ORDER ")):
                    continue
                kind, seed, month, loads, hits, moves, gained, lost = line.split()
                key = dataset, int(seed), month
                require(baseline[key] == (int(loads), int(hits)), key)
                require(
                    (kind == "LOCAL" and key not in changes)
                    or (kind == "ORDER" and len(changes.get(key, ())) == 3),
                    key,
                )
                changes[key] = changes.get(key, ()) + (
                    int(moves),
                    int(gained),
                    int(lost),
                )
    else:
        with TARGET.open() as source:
            rows = csv.reader(source)
            require(next(rows) == HEADER, "header")
            for dataset, seed, month, *values in rows:
                key = dataset, int(seed), month
                require(key not in changes, key)
                changes[key] = tuple(map(int, values))
    require(changes.keys() == baseline.keys(), "missing or extra months")
    totals = {}
    for key, (loads, hits) in baseline.items():
        moves, gained, lost, swaps, added, removed = changes[key]
        require(0 <= gained <= loads - hits and 0 <= lost <= hits, key)
        require(gained + lost <= moves <= loads, key)
        require(0 <= added <= swaps <= loads, key)
        require(
            0 <= removed <= min(swaps, hits) and swaps - removed <= loads - hits, key
        )
        values = (
            loads,
            hits,
            moves,
            gained,
            lost,
            hits + gained - lost,
            swaps,
            added,
            removed,
            hits + added - removed,
        )
        prior = totals.get(key[1], (0,) * len(values))
        totals[key[1]] = tuple(a + b for a, b in zip(prior, values))
    require(
        totals[212] == (9510, 7200, 170, 22, 26, 7196, 1106, 716, 727, 7189), "seed 212"
    )
    require(set(totals) == set(range(212, 232)), "orders")
    if logs:
        with TARGET.open("w", newline="") as target:
            writer = csv.writer(target, lineterminator="\n")
            writer.writerow(HEADER)
            for key in sorted(changes):
                writer.writerow((*key, *changes[key]))
    deltas = [v[5] - v[1] for v in totals.values()]
    order = [v[-1] - v[1] for v in totals.values()]
    print(
        "PASS personal timing paired months",
        len(changes),
        "seed 212",
        totals[212],
        "net range",
        min(deltas),
        max(deltas),
        "order range",
        min(order),
        max(order),
    )


if __name__ == "__main__":
    require(len(sys.argv) <= 2, "usage check_personal.py [log-directory]")
    main(Path(sys.argv[1]) if len(sys.argv) == 2 else None)
