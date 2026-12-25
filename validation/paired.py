"""Exact descriptive sign flips over paired months, with no independence claim."""

import itertools
from pathlib import Path
import sys

months = [f"2017-{m:02d}" for m in range(7, 13)]
pairs, totals = {}, {}
for line in Path(sys.argv[1]).read_text().splitlines():
    if line.startswith("PAIR "):
        _, month, method, count, hits = line.split()
        if (
            (month, method) in pairs
            or month not in months
            or not 0 <= int(hits) <= int(count)
        ):
            raise ValueError(line)
        pairs[month, method] = int(count), int(hits)
    if line.startswith("PREFETCH "):
        _, method, *values = line.split()
        if method in totals:
            raise ValueError(line)
        totals[method] = list(map(int, values))

for method in (
    "auto-2",
    "matched-frequent",
    "matched-logistic",
    "cautious",
    "matched-auto",
):
    demand, count, hits, wasted, misses, calls = totals[method]
    combined = tuple(map(sum, zip(*(pairs[m, method] for m in months))))
    if combined != (count, hits) or (wasted, misses, calls) != (
        count - hits,
        demand - hits,
        demand + count - hits,
    ):
        raise ValueError(method)
    print(method, count, hits, wasted, calls)
for a, b in (
    ("auto-2", "matched-frequent"),
    ("auto-2", "matched-logistic"),
    ("cautious", "matched-auto"),
):
    if any(pairs[m, a][0] != pairs[m, b][0] for m in months):
        raise ValueError("Mismatched budgets")
    diffs = [pairs[m, a][1] - pairs[m, b][1] for m in months]
    null = [
        sum(d * s for d, s in zip(diffs, signs))
        for signs in itertools.product((-1, 1), repeat=len(diffs))
    ]
    print(
        a,
        b,
        diffs,
        sum(diffs),
        sum(abs(x) >= abs(sum(diffs)) for x in null) / len(null),
    )
