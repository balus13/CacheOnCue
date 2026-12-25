"""Replay a delayed per-dataset choice. No current-month label controls the decision."""

import csv
from collections import defaultdict, deque
from pathlib import Path


def choices(rows):
    prior = deque(maxlen=3)
    previous = None
    for row in rows:
        year, month = map(int, row["month"].split("-"))
        index = 12 * year + month
        if previous is not None and index != previous + 1:
            raise ValueError("Expected consecutive closed months")
        method = (
            "recent-history" if len(prior) == 3 and sum(prior) > 0 else "by-history"
        )
        yield method
        prior.append(int(row["recent-history"]) - int(row["by-history"]))
        previous = index


if __name__ == "__main__":
    datasets = defaultdict(list)
    with Path(__file__).with_name("recent.csv").open() as stream:
        for row in csv.DictReader(stream):
            datasets[row["dataset"]].append(row)
    if len(datasets) != 13 or any(len(rows) != 6 for rows in datasets.values()):
        raise ValueError("Incomplete panel")
    totals = defaultdict(lambda: [0, 0, 0, 0])
    for name, rows in datasets.items():
        rows.sort(key=lambda r: r["month"])
        selected = list(choices(rows))
        for i, method in enumerate(selected):
            trial = [dict(r) for r in rows]
            trial[i].update({"recent-history": "0", "by-history": "1000000"})
            if list(choices(trial))[: i + 1] != selected[: i + 1]:
                raise ValueError("A label changed a decision before it closed")
            row = rows[i]
            group = (
                "extra" if name in ("movielens2000", "movielens2001") else "original"
            )
            values = [
                int(row[k]) for k in ("loads", "by-history", "recent-history", method)
            ]
            totals[group] = [a + b for a, b in zip(totals[group], values)]
    for group, values in totals.items():
        print(group, "loads, history, recent, delayed", *values)
