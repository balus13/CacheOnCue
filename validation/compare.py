"""Read eight named ReplayKt outputs and compare policies at equal monthly budgets."""

from itertools import product
from pathlib import Path
import sys

sources = [
    "cdnow",
    "retail",
    "retail2010",
    "movielens",
    "movielens2004",
    "movielens2005",
    "movielens2006",
    "movielens2008",
]
policies = [
    "auto-2",
    "matched-frequent",
    "matched-recent",
    "matched-probability",
    "matched-logistic",
]
print("| Period | Loads | Automatic | Frequency | Recency | Probability | Logistic |")
print("|---|---:|---:|---:|---:|---:|---:|")
rows = []
for source in sources:
    raw = Path(sys.argv[1] + source + ".out").read_text().splitlines()
    data = {}
    for line in raw:
        if not line.startswith("PREFETCH "):
            continue
        _, name, *fields = line.split()
        demand, loads, hits, unused, misses, calls = map(int, fields)
        if name in data or not (
            0 <= hits <= min(demand, loads)
            and (unused, misses, calls)
            == (loads - hits, demand - hits, demand + loads - hits)
        ):
            raise ValueError(line)
        data[name] = (loads, hits)
    if len({data[k][0] for k in policies}) != 1:
        raise ValueError("Load mismatch " + source)
    row = [data["auto-2"][0]] + [data[k][1] for k in policies]
    rows.append(row)
    print("|", source, "|", " | ".join(map(str, row)), "|")
print("| Total |", " | ".join(str(sum(col)) for col in zip(*rows)), "|")
for column in (2, 5):
    diffs = [
        sum(r[1] - r[column] for r in block)
        for block in (rows[:1], rows[1:3], rows[3:])
    ]
    permutations = [
        sum(d * s for d, s in zip(diffs, signs)) for signs in product((-1, 1), repeat=3)
    ]
    p = sum(abs(x) >= abs(sum(diffs)) for x in permutations) / len(permutations)
    print(
        f"\nFamily differences against {policies[column - 1]} are {diffs}. Two-sided sign-flip p = {p}."
    )
