"""Check paired load budgets and report changes in first-event hits."""

import csv
from collections import defaultdict
from pathlib import Path
import sys

methods = ("auto-2", "by-day", "matched-frequent", "matched-logistic", "by-history")
fields = ["dataset", "month", "loads", *methods]
target = Path(__file__).with_name("history.csv")


def extract(name, source):
    pairs = defaultdict(dict)
    for line in source.read_text().splitlines():
        if not line.startswith("PAIR "):
            continue
        _, month, method, loads, hits = line.split()
        if method in methods:
            if method in pairs[month]:
                raise ValueError("Duplicate observation")
            pairs[month][method] = int(loads), int(hits)
    for month, scores in sorted(pairs.items()):
        counts = {scores[m][0] for m in methods}
        if len(counts) != 1:
            raise ValueError("Unequal monthly budgets")
        yield [name, month, counts.pop(), *(scores[m][1] for m in methods)]


if len(sys.argv) > 1:
    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow(fields)
    for arg in sorted(sys.argv[1:]):
        name, path = arg.split("=", 1)
        writer.writerows(extract(name, Path(path)))
    sys.exit()

data = defaultdict(dict)
with target.open() as stream:
    table = csv.DictReader(stream)
    if table.fieldnames != fields:
        raise ValueError("Unexpected columns")
    for row in table:
        key = row["dataset"]
        month = row["month"]
        values = [int(row[k]) for k in fields[2:]]
        if month in data[key] or any(not 0 <= n <= values[0] for n in values[1:]):
            raise ValueError(row)
        data[key][month] = values
if len(data) != 11 or any(len(v) != 6 for v in data.values()):
    raise ValueError("Expected eleven six-month windows")
with target.with_name("calendar.csv").open() as stream:
    baseline = list(csv.DictReader(stream))
if len(baseline) != 60 or set(data) != {r["dataset"] for r in baseline} | {
    "movielens2002"
}:
    raise ValueError("Unexpected baseline")
for row in baseline:
    expected = [int(row[field]) for field in fields[2:-1]]
    if data[row["dataset"]][row["month"]][:-1] != expected:
        raise ValueError(("Changed control", row))
if sorted(data["movielens2002"]) != [f"2002-{month:02d}" for month in range(6, 12)]:
    raise ValueError("Holdout dates changed")
for key, monthly in data.items():
    totals = list(map(sum, zip(*monthly.values())))
    print(key, *totals, "delta", totals[-1] - totals[2])
print("Pooled", *map(sum, zip(*(v for d in data.values() for v in d.values()))))
