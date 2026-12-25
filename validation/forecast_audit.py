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


REFERENCE = {
    (r["dataset"], int(r["seed"]), r["month"]): (int(r["loads"]), int(r["hits"]))
    for r in tables("shadow.csv")
}
DEVELOPMENT = sorted({name for name, _, _ in REFERENCE} - {"superuser"})


def load(folder, name, extra=False):
    totals, events = {}, defaultdict(list)
    with (folder / (name + ".out")).open() as source:
        for line in source:
            if line.startswith("CASE "):
                _, seed, month, original, center, history, actual = line.split()
                events[int(seed), month].append(
                    (
                        int(original),
                        int(center),
                        tuple(map(int, history.split(","))),
                        int(actual),
                    )
                )
            elif line.startswith("TOTAL "):
                _, seed, month, n, hits = line.split()
                key = int(seed), month
                require(key not in totals, key)
                totals[key] = int(n), int(hits)
    expected = {(s, m): v for (d, s, m), v in REFERENCE.items() if d == name}
    if expected:
        require(totals == expected, name)
    elif extra and name in ("atl", "den"):
        require(
            set(totals)
            == {(s, f"2019-{m:02}") for s in range(212, 232) for m in range(7, 13)},
            name,
        )
    elif extra and name in ("houston", "nyc23"):
        year = 2011 if name == "houston" else 2023
        require(
            set(totals)
            == {(s, f"{year}-{m:02}") for s in range(212, 232) for m in range(7, 13)},
            name,
        )
    elif extra and name in ("flights", "alpha", "otc"):
        months = (
            [f"2013-{m:02}" for m in range(7, 13)]
            if name == "flights"
            else [f"2014-{m:02}" for m in range(1, 7)]
        )
        require(set(totals) == {(s, m) for s in range(212, 232) for m in months}, name)
    elif extra and name in ("stack1", "stack2", "stack3", "stack4", "stack5"):
        months = "2015-09 2015-10 2015-11 2015-12 2016-01 2016-02".split()
        require(set(totals) == {(s, m) for s in range(212, 232) for m in months}, name)
    elif name == "stack":
        reference = {
            (int(r["seed"]), r["month"]): (int(r["loads"]), int(r["hits"]))
            for r in tables("stack-reference.csv")
        }
        months = "2015-09 2015-10 2015-11 2015-12 2016-01 2016-02".split()
        require(
            totals == reference
            and set(totals)
            == {(seed, month) for seed in range(212, 232) for month in months},
            name,
        )
    elif name == "titles":
        reference = {
            (int(r["seed"]), r["month"]): (int(r["loads"]), int(r["hits"]))
            for r in tables("title-reference.csv")
        }
        require(totals == reference, "title monthly counts")
        require(
            set(totals)
            == {
                (seed, f"2016-{m:02}") for seed in range(212, 232) for m in range(7, 13)
            },
            name,
        )
    elif name == "wiki":
        require(
            set(totals)
            == {
                (seed, f"2007-{m:02}") for seed in range(212, 232) for m in range(7, 13)
            },
            name,
        )
    else:
        raise ValueError("Unexpected panel")
    require(set(events) <= set(totals) and len(totals) == 120, name)
    for (seed, month), (n, hits) in sorted(totals.items()):
        rows = events[seed, month]
        require(
            len(rows) == n and sum(hit(c, y) for _, c, _, y in rows) == hits,
            (name, seed, month),
        )
        yield seed, month, rows


def hit(center, actual):
    return int(actual > 0 and abs(actual - center) <= 3)


def bounds(original, last):
    if original < 4 or original > last - 3:
        return original, original
    return max(4, original - 3), min(last - 3, original + 3)


def cause(original, center, actual, last):
    low, high = bounds(original, last)
    require(
        1 <= original <= last and low <= center <= high and 0 <= actual <= last, "date"
    )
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
    return (
        "regular"
        if 4 * sum(hit(center, d) for d in history) >= 3 * len(history)
        else "variable"
    )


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
            print(
                name,
                label,
                *(
                    buckets[label][f]
                    for f in ("loads", "hits", "absent", "inside", "outside")
                ),
                sep=",",
            )


def ensemble(original, center, history, last):
    low, high = bounds(original, last)
    require(low <= center <= high, "incumbent")
    if low == high:
        return center

    def vote(days):
        def score(candidate):
            return (
                sum(hit(candidate, d) for d in days),
                -abs(candidate - center),
                -candidate,
            )

        return max(range(low, high + 1), key=score)

    return sorted((center, vote(history), vote(history[-3:])))[1]


def comparisons(folder, names):
    print("dataset,seed,loads,hits,moved,gains,losses")
    for name in names:
        sums = defaultdict(Counter)
        for seed, month, rows in load(folder, name):
            total = sums[seed]
            last = month_length(month)
            for original, center, history, actual in rows:
                proposal = ensemble(original, center, history, last)
                before, after = hit(center, actual), hit(proposal, actual)
                total["loads"] += 1
                total["hits"] += before
                total["moved"] += proposal != center
                total["gains"] += after > before
                total["losses"] += after < before
        for seed, total in sums.items():
            print(
                name,
                seed,
                *(total[k] for k in ("loads", "hits", "moved", "gains", "losses")),
                sep=",",
            )


METRICS = ("loads", "hits", "moved", "gains", "losses", "enabled")


def adaptive(folder, names):
    print(
        "dataset",
        "seed",
        "month",
        *(g + "_" + m for g in GROUPS for m in METRICS),
        sep=",",
    )
    for name in names:
        past = defaultdict(list)
        for seed, month, rows in load(folder, name):
            last = month_length(month)
            serial = int(month[:4]) * 12 + int(month[5:])
            buckets = {}
            for label in GROUPS:
                prior = past[seed, label]
                require(all(t < serial for t, _ in prior), "nonchronological feedback")
                enabled = sum(net for t, net in prior if serial - t <= 3) > 0
                buckets[label] = Counter(enabled=int(enabled))
            for original, center, history, actual in rows:
                label = segment(center, history)
                proposal = ensemble(original, center, history, last)
                target = buckets[label]
                before, after = hit(center, actual), hit(proposal, actual)
                target["loads"] += 1
                target["hits"] += before
                target["moved"] += proposal != center
                target["gains"] += after > before
                target["losses"] += after < before
            for label, bucket in buckets.items():
                past[seed, label].append((serial, bucket["gains"] - bucket["losses"]))
            print(
                name,
                seed,
                month,
                *(buckets[g][m] for g in GROUPS for m in METRICS),
                sep=",",
            )


if __name__ == "__main__":
    actions = {
        "misses": summary,
        "segments": segments,
        "ensemble": comparisons,
        "adaptive": adaptive,
    }
    require(
        len(sys.argv) in (3, 4) and (len(sys.argv) == 3 or sys.argv[3] == "--external"),
        "arguments",
    )
    names = ["superuser", "wiki"] if len(sys.argv) == 4 else DEVELOPMENT
    actions[sys.argv[1]](Path(sys.argv[2]), names)
