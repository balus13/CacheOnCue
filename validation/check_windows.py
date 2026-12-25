"""Rebuild or validate the RC28 paired tables. No customer identifiers or raw logs."""

import csv
from pathlib import Path
import sys

root = Path(__file__).resolve().parent
fields = "loads rc22 pooled drift sparse kept kept_hits gained lost".split()
cold = "eligible issued last_day provisional".split()
audit = "pool_moves drift_moves sparse_moves equal_loads equal_hits expensive_loads expensive_hits".split()
if not __debug__:
    raise ValueError("Validation requires assertions")
seeds = range(212, 232)


def read(name):
    with (root / name).open(newline="") as stream:
        yield from csv.DictReader(stream)


def check(values):
    loads, baseline, pooled, drift, sparse, kept, hits, gained, lost = values
    assert min(values) >= 0 and max(baseline, pooled, drift, sparse, kept) <= loads
    assert hits <= min(kept, sparse) and sparse - hits <= loads - kept
    assert (
        lost <= baseline
        and gained <= loads - baseline
        and sparse == baseline + gained - lost
    )


def total(items):
    return tuple(sum(col) for col in zip(*items))


def save(name, columns, data):
    with (root / name).open("w", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(columns)
        for key, values in sorted(data.items()):
            writer.writerow([*key, *values])


reference = {
    (r["dataset"], r["month"]): (int(r["loads"]), int(r["after"]))
    for r in read("center.csv")
}
months = set(reference)
assert len(months) == 84
for dataset, year in (("email", 2001), ("math", 2015), ("ubuntu", 2015)):
    start = 11 if dataset == "email" else 8
    for i in range(start, start + 6):
        months.add((dataset, f"{year + i // 12}-{1 + i % 12:02}"))
names = sorted(set(d for d, m in months))
orders = {(d, s) for d in names for s in seeds}
if len(sys.argv) == 2:
    monthly, aggregate = {}, {}
    for d in names:
        periods = sorted(m for dataset, m in months if d == dataset)
        pairs, short, details = {}, {}, {}
        for line in (Path(sys.argv[1]) / (d + ".out")).read_text().splitlines():
            if line.startswith("WINDOWS "):
                _, seed, m, *values = line.split()
                key = int(seed), m
                assert key not in pairs
                pairs[key] = tuple(map(int, values))
                check(pairs[key])
            elif line.startswith("AUDIT "):
                _, m, *values = line.split()
                assert m not in details
                details[m] = tuple(map(int, values))
            elif line.startswith("COLD "):
                _, m, *values = line.split()
                assert m not in short
                short[m] = tuple(map(int, values))
        assert set(short) == set(periods) == set(details)
        assert set(pairs) == {(s, m) for s in seeds for m in periods}
        for m in periods:
            assert len({pairs[s, m][0] for s in seeds}) == 1
            monthly[d, m] = pairs[212, m] + short[m] + details[m]
        for s in seeds:
            aggregate[d, s] = total(pairs[s, m] for m in periods)
    save("windows.csv", ["dataset", "month", *fields, *cold, *audit], monthly)
    save("window-orders.csv", ["dataset", "seed", *fields], aggregate)

monthly, aggregate = {}, {}
for r in read("windows.csv"):
    key = r["dataset"], r["month"]
    assert key not in monthly
    values = tuple(int(r[k]) for k in fields + cold + audit)
    check(values[:9])
    eligible, issued, prior, proposed = values[9:13]
    moves, drift, activity, equal, good, expensive, kept = values[13:]
    assert 0 <= min(moves, drift, activity) <= max(moves, drift, activity) <= values[0]
    assert moves >= abs(values[2] - values[1])
    assert drift >= abs(values[3] - values[2]) and activity >= abs(
        values[4] - values[3]
    )
    assert 0 <= kept <= good <= values[6] and 0 <= expensive <= equal <= values[5]
    assert kept <= expensive and good - kept <= equal - expensive
    assert values[6] - good <= values[5] - equal
    assert 0 <= min(prior, proposed) <= max(prior, proposed) <= issued <= eligible
    if key in reference:
        assert values[:2] == reference[key]
    monthly[key] = values
assert set(monthly) == months
for r in read("window-orders.csv"):
    key = r["dataset"], int(r["seed"])
    assert key not in aggregate
    aggregate[key] = tuple(int(r[k]) for k in fields)
    check(aggregate[key])
assert set(aggregate) == orders
for r in read("center-orders.csv"):
    assert aggregate[r["dataset"], int(r["seed"])][:2] == (
        int(r["loads"]),
        int(r["after"]),
    )
for d in names:
    assert aggregate[d, 212] == total(
        v[:9] for (source, m), v in monthly.items() if source == d
    )
    assert len({aggregate[d, s][0] for s in seeds}) == 1
for group in ("development", "email", "math", "ubuntu", "external"):
    datasets = [
        d
        for d in names
        if (
            d not in ("email", "math", "ubuntu")
            if group == "development"
            else d in ("math", "ubuntu")
            if group == "external"
            else d == group
        )
    ]
    primary = total(v for (d, m), v in monthly.items() if d in datasets)
    print(group, dict(zip(fields + cold + audit, primary)))
    scores = [total(aggregate[d, s] for d in datasets) for s in seeds]
    for label, delta in (
        ("sparse vs RC22", [v[4] - v[1] for v in scores]),
        ("veto utility vs sparse", [v[0] - v[5] - 3 * (v[4] - v[6]) for v in scores]),
    ):
        print(label, min(delta), max(delta), "wins", sum(x > 0 for x in delta))
