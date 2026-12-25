"""Verify chronological history selection independently against the RC28 panel."""

import csv
from pathlib import Path
import sys

if not __debug__:
    raise ValueError("Enable assertions")
root = Path(__file__).parent
target = root / "gate.csv"
header = "dataset seed month loads regular recent prefer selected".split()
with (root / "window-orders.csv").open() as f:
    base = {
        (r["dataset"], int(r["seed"])): (int(r["loads"]), int(r["sparse"]))
        for r in csv.DictReader(f)
    }
with (root / "windows.csv").open() as f:
    months = {
        (r["dataset"], r["month"]): (int(r["loads"]), int(r["sparse"]))
        for r in csv.DictReader(f)
    }
if len(sys.argv) == 2:
    rows = []
    for dataset in sorted({key[0] for key in base}):
        for line in (Path(sys.argv[1]) / (dataset + ".out")).read_text().splitlines():
            if line.startswith("GATE "):
                rows.append([dataset, *line.split()[1:]])
else:
    with target.open() as f:
        reader = csv.reader(f)
        assert next(reader) == header
        rows = list(reader)
groups = {}
for dataset, seed, month, loads, regular, recent, prefer, selected in rows:
    key = dataset, int(seed)
    pair = dataset, month
    n, old, new, result = map(int, (loads, regular, recent, selected))
    assert key in base and pair in months and 0 <= min(old, new) <= max(old, new) <= n
    if key[1] == 212:
        assert (n, old) == months[pair]
    history = groups.setdefault(key, {})
    year, m = map(int, month.split("-"))
    index = year * 12 + m
    assert not history or index == max(history) + 1
    gains = [v[2] - v[1] for t, v in history.items() if index - t <= 3]
    choice = sum(g > 0 for g in gains) >= 2 and sum(gains) >= 2
    assert prefer == str(choice).lower() and result == (new if choice else old)
    history[index] = n, old, new, result
assert groups.keys() == base.keys()
for k, records in groups.items():
    assert len(records) == 6
    assert tuple(map(sum, list(zip(*records.values()))[:2])) == base[k]
if len(sys.argv) == 2:
    with target.open("w", newline="") as f:
        writer = csv.writer(f, lineterminator="\n")
        writer.writerow(header)
        writer.writerows(rows)
for seed in range(212, 232):
    panel = [v for (_, s), h in groups.items() if s == seed for v in h.values()]
    print(seed, *map(sum, zip(*panel)))
