"""Verify sensitivity to candidate ordering across identical budgets and observations."""

from collections import defaultdict
import csv
from pathlib import Path
import sys

fields = ["dataset", "seed", "loads", "by-day", "by-history"]
root = Path(__file__).parent
control = defaultdict(lambda: [0, 0, 0])
with (root / "history.csv").open() as stream:
    for row in csv.DictReader(stream):
        for i, name in enumerate(fields[2:]):
            control[row["dataset"]][i] += int(row[name])

results = defaultdict(dict)


def add(name, values):
    seed, loads, day, personal = map(int, values)
    if name not in control or seed in results[name] or not 212 <= seed <= 231:
        raise ValueError((name, seed))
    if (
        loads != control[name][0]
        or not 0 <= min(day, personal) <= max(day, personal) <= loads
    ):
        raise ValueError("Invalid hit count or changed budget")
    results[name][seed] = [loads, day, personal]


if len(sys.argv) > 1:
    for arg in sys.argv[1:]:
        name, path = arg.split("=", 1)
        for line in Path(path).read_text().splitlines():
            if line.startswith("HISTORY_TIES "):
                add(name, line.split()[1:])
else:
    with (root / "history-ties.csv").open() as stream:
        reader = csv.reader(stream)
        if next(reader) != fields:
            raise ValueError("Invalid tie study header")
        for name, *values in reader:
            add(name, values)

for name, totals in control.items():
    if len(results[name]) != 20 or results[name][212] != totals:
        raise ValueError(f"Missing trials or changed control for {name}")

if len(sys.argv) > 1:
    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow(fields)
    for name in sorted(results):
        for seed, values in sorted(results[name].items()):
            writer.writerow([name, seed, *values])
else:
    for label, names in [
        ("all", list(control)),
        ("without Journey", sorted(set(control) - {"journey"})),
        ("2002", ["movielens2002"]),
    ]:
        gains = [
            sum(results[n][s][2] - results[n][s][1] for n in names)
            for s in range(212, 232)
        ]
        print(
            label,
            "min",
            min(gains),
            "max",
            max(gains),
            "wins",
            sum(x > 0 for x in gains),
        )
