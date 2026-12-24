"""Replay-only comparisons. CASE lines stay local and contain no key identifiers."""
from collections import Counter, defaultdict
from datetime import date
from pathlib import Path
import csv
import sys

ROOT = Path(__file__).resolve().parent


def require(ok, detail):
    if not ok:
        raise ValueError(f"Forecast audit failed at {detail}")


def tables(name):
    with (ROOT / name).open() as source:
        return list(csv.DictReader(source))


REFERENCE = {(r["dataset"], int(r["seed"]), r["month"]): (int(r["loads"]), int(r["hits"]))
             for r in tables("shadow.csv")}
DEVELOPMENT = sorted({name for name, _, _ in REFERENCE} - {"superuser"})


def load(folder, name):
    totals, events = {}, defaultdict(list)
    with (folder / (name + ".out")).open() as source:
        for line in source:
            if line.startswith("CASE "):
                _, seed, month, original, center, history, actual = line.split()
                events[int(seed), month].append((int(original), int(center),
                                                 tuple(map(int, history.split(","))), int(actual)))
            elif line.startswith("TOTAL "):
                _, seed, month, n, hits = line.split()
                key = int(seed), month
                require(key not in totals, key)
                totals[key] = int(n), int(hits)
    expected = {(s, m): v for (d, s, m), v in REFERENCE.items() if d == name}
    if expected:
        require(totals == expected, name)
    require(set(events) <= set(totals) and len(totals) == 120, name)
    for (seed, month), (n, hits) in sorted(totals.items()):
        rows = events[seed, month]
        require(len(rows) == n and sum(hit(c, y) for _, c, _, y in rows) == hits, (name, seed, month))
        yield seed, month, rows


def hit(center, actual):
    return int(actual > 0 and abs(actual - center) <= 3)


def bounds(original, last):
    if original < 4 or original > last - 3:
        return original, original
    return max(4, original - 3), min(last - 3, original + 3)


def cause(original, center, actual, last):
    low, high = bounds(original, last)
    require(1 <= original <= last and low <= center <= high and 0 <= actual <= last, "date")
    if hit(center, actual):
        return "hits"
    if not actual:
        return "absent"
    side = "early" if actual < center else "late"
    return side + ("_inside" if low - 3 <= actual <= high + 3 else "_outside")


def month_length(month):
    first = date.fromisoformat(month + "-01")
    following = date(first.year + (first.month == 12), first.month % 12 + 1, 1)
    return (following - first).days


def summary(folder, names):
    fields = "hits absent early_inside late_inside early_outside late_outside".split()
    print("dataset", *fields, sep=",")
    for name in names:
        counts = Counter()
        for seed, month, rows in load(folder, name):
            if seed != 212:
                continue
            last = month_length(month)
            for original, center, _, actual in rows:
                counts[cause(original, center, actual, last)] += 1
        print(name, *(counts[f] for f in fields), sep=",")



GROUPS = ("limited", "regular", "variable")


def segment(center, history):
    require(1 <= len(history) <= 12 and all(0 <= d <= 31 for d in history), "history")
    active = sum(d > 0 for d in history)
    if active < 6:
        return "limited"
    return "regular" if 4 * sum(hit(center, d) for d in history) >= 3 * len(history) else "variable"


def segments(folder, names):
    print("dataset,segment,loads,hits,absent,inside,outside")
    for name in names:
        buckets = defaultdict(Counter)
        for seed, month, rows in load(folder, name):
            if seed != 212:
                continue
            last = month_length(month)
            for original, center, history, actual in rows:
                bucket = buckets[segment(center, history)]
                bucket["loads"] += 1
                bucket[cause(original, center, actual, last).split("_")[-1]] += 1
        for label in GROUPS:
            print(name, label, *(buckets[label][f] for f in ("loads", "hits", "absent", "inside", "outside")), sep=",")


if __name__ == "__main__":
    {"misses": summary, "segments": segments}[sys.argv[1]](Path(sys.argv[2]), DEVELOPMENT)
