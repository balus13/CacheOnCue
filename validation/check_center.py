"""Check paired timing results or rebuild both tables from MONTHLY_PAIRS logs."""

import csv
import sys
from pathlib import Path

root = Path(__file__).parent
seeds = range(212, 232)
fresh = "movielens1999"
fields = "loads before after moved gained lost".split()


def rows(name):
    with (root / (name + ".csv")).open(newline="") as stream:
        yield from csv.DictReader(stream)


def check(values):
    loads, before, after, moved, gained, lost = values
    assert min(values) >= 0 and gained + lost <= moved <= loads
    assert lost <= before and gained <= loads - before
    assert after == before + gained - lost
    return values


def total(items):
    return tuple(map(sum, zip(*items)))


def table(name, key, expected, generated):
    path = root / (name + ".csv")
    if generated:
        assert generated.keys() == expected
        with path.open("w", newline="") as stream:
            writer = csv.writer(stream, lineterminator="\n")
            writer.writerow(["dataset", key, *fields])
            for pair, values in sorted(generated.items()):
                writer.writerow([*pair, *values])
    result = {}
    for row in rows(name):
        pair = row["dataset"], row[key] if key == "month" else int(row[key])
        assert pair not in result, pair
        result[pair] = check(tuple(int(row[f]) for f in fields))
    assert result.keys() == expected
    return result


control = {
    (r["dataset"], r["month"]): (int(r["loads"]), int(r["by-history"]))
    for r in rows("recent")
}
assert len(control) == 78
months = set(control) | {(fresh, f"1999-{m:02}") for m in range(6, 12)}
datasets = sorted({d for d, m in months})
orders = {(d, s) for d in datasets for s in seeds}
primary, sums = {}, {}
if len(sys.argv) == 2:
    for d in datasets:
        data = {}
        for line in (Path(sys.argv[1]) / f"test22-{d}.out").read_text().splitlines():
            if line.startswith("CENTER "):
                _, seed, month, *values = line.split()
                key = int(seed), month
                assert key not in data
                data[key] = check(tuple(map(int, values)))
        periods = sorted(m for dataset, m in months if dataset == d)
        assert set(data) == {(s, m) for s in seeds for m in periods}
        for m in periods:
            primary[d, m] = data[212, m]
            assert all(data[s, m][0] == data[212, m][0] for s in seeds)
        for s in seeds:
            sums[d, s] = total(data[s, m] for m in periods)
monthly = table("center", "month", months, primary)
aggregate = table("center-orders", "seed", orders, sums)
for pair, expected in control.items():
    assert monthly[pair][:2] == expected, pair
for row in rows("history-ties"):
    pair = row["dataset"], int(row["seed"])
    assert aggregate[pair][:2] == (int(row["loads"]), int(row["by-history"])), pair
for d in datasets:
    assert (
        total(v for (dataset, m), v in monthly.items() if dataset == d)
        == aggregate[d, 212]
    )
    assert len({aggregate[d, s][0] for s in seeds}) == 1
for label in [*datasets, "prior"]:
    group = [d for d in datasets if d != fresh] if label == "prior" else [label]
    results = [total(aggregate[d, s] for d in group) for s in seeds]
    delta = [v[2] - v[1] for v in results]
    print(
        label,
        *results[0],
        "range",
        min(delta),
        max(delta),
        "wins",
        sum(x > 0 for x in delta),
    )
