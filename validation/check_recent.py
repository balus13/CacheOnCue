"""Check paired budgets and report the cost of narrower windows and shorter lists."""

import csv
from collections import defaultdict
from pathlib import Path
import sys

base = Path(__file__).parent
methods = ["by-day", "by-history", "recent-history", "reduced-day", "reduced-history"]
fields = [
    "dataset",
    "month",
    "loads",
    *methods[:3],
    "reduced",
    *methods[3:],
    "days_saved",
    "missed",
]
old = {
    (r["dataset"], r["month"]): r for r in csv.DictReader((base / "history.csv").open())
}
fresh = {
    (f"movielens{year}", f"{year}-{m:02d}")
    for year in (2000, 2001)
    for m in range(6, 12)
}
expected = set(old) | fresh


def extract(arg):
    name, file = arg.split("=", 1)
    grouped = defaultdict(dict)
    for line in Path(file).read_text().splitlines():
        if line.startswith("PAIR "):
            _, month, label, count, hits = line.split()
            if label not in methods:
                continue
        elif line.startswith("WIDTH "):
            label = "width"
            _, month, count, hits = line.split()
        else:
            continue
        if label in grouped[month]:
            raise ValueError("Duplicate score")
        grouped[month][label] = (int(count), int(hits))
    for month, group in sorted(grouped.items()):
        counts, hits = zip(*(group[key] for key in methods))
        if len(set(counts[:3])) != 1 or counts[3] != counts[4]:
            raise ValueError("Unpaired budgets")
        yield [name, month, counts[0], *hits[:3], counts[3], *hits[3:], *group["width"]]


if len(sys.argv) > 1:
    rows = [row for arg in sorted(sys.argv[1:]) for row in extract(arg)]
else:
    with (base / "recent.csv").open() as stream:
        reader = csv.reader(stream)
        if next(reader) != fields:
            raise ValueError("Unexpected columns")
        rows = list(reader)
seen = set()
totals = defaultdict(lambda: [0] * 9)
for name, month, *values in rows:
    key = name, month
    if key not in expected or key in seen:
        raise ValueError(key)
    seen.add(key)
    n, day, history, recent, cap, d, h, saved, lost = numbers = list(map(int, values))
    if (
        min(numbers) < 0
        or max(day, history, recent) > n
        or cap != 3 * n // 4
        or max(d, h) > cap
    ):
        raise ValueError(key)
    if (
        h > history
        or history - h > n - cap
        or d > day
        or day - d > n - cap
        or lost > min(history, saved)
        or saved > 4 * n
    ):
        raise ValueError(key)
    if key in old and [n, day, history] != [int(old[key][k]) for k in fields[2:5]]:
        raise ValueError("RC12 control changed")
    total = totals["holdout" if key in fresh else "original"]
    for i, value in enumerate(numbers):
        total[i] += value
if seen != expected:
    raise ValueError("Incomplete replay")
if len(sys.argv) > 1:
    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow(fields)
    writer.writerows(rows)
else:
    for panel, total in totals.items():
        print(panel, dict(zip(fields[2:], total)))
