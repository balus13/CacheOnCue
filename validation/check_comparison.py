"""Cross-check the frozen RC37 report. Optional arguments point to raw replay logs."""

import csv
from pathlib import Path
import sys

root = Path(__file__).resolve().parent


def require(condition, detail):
    if not condition:
        raise SystemExit(f"RC37 comparison mismatch at {detail}")


def read(name):
    with (root / name).open(encoding="utf-8") as source:
        return list(csv.DictReader(source))


def replay(lines, key):
    rows = [line.split() for line in lines if line.startswith(f"PREFETCH {key} ")]
    require(len(rows) == 1, key)
    return list(map(int, rows[0][2:5]))


def compare(dataset, paired, extended):
    left = (paired / f"base-{dataset}.log").read_bytes()
    require(left == (paired / f"current-{dataset}.log").read_bytes(), dataset)
    base = replay(left.decode().splitlines(), "auto-2")
    lines = (extended / f"{dataset}.out").read_text().splitlines()
    require(base == replay(lines, "auto-2"), dataset)
    history = replay(lines, "by-history")
    require(history[:2] == base[:2], dataset)
    months = [line.split() for line in lines if line.startswith("WINDOWS 212 ")]
    require(len(months) == len({row[2] for row in months}) == 6, dataset)
    sums = [sum(int(row[i]) for row in months) for i in (3, 4, 7)]
    require(sums[0] == base[1], dataset)
    return base + [base[2], history[2], *sums[1:]]


def main(args):
    require(len(args) in (0, 2), "expected zero or two log directories")
    windows = read("windows.csv")
    rows = read("rc37-comparison.csv")
    require(len(rows) == len({r["dataset"] for r in rows}) == 17, "dataset count")
    require(len(windows) == 102, "month count")
    totals = [0] * 7
    for row in rows:
        dataset = row.pop("dataset")
        values = list(map(int, row.values()))
        demand, loads, old, new, history, suggested, activity = values
        require(
            old == new and all(0 <= n <= loads <= demand for n in values[2:]), dataset
        )
        panel = [r for r in windows if r["dataset"] == dataset]
        require(len(panel) == len({r["month"] for r in panel}) == 6, dataset)
        for key, expected in (
            ("loads", loads),
            ("rc22", suggested),
            ("sparse", activity),
        ):
            require(sum(int(r[key]) for r in panel) == expected, dataset)
        if args:
            require(compare(dataset, *map(Path, args)) == values, dataset)
        totals = [a + b for a, b in zip(totals, values)]
    require(totals == [90536, 9510, 6522, 6522, 7131, 7194, 7200], totals)
    print("PASS RC37 replay", "with raw logs" if args else "summary", *totals)


if __name__ == "__main__":
    main(sys.argv[1:])
