"""Pair the frozen RC39-42 alternatives against the same monthly RC38 loads."""

import csv
from collections import defaultdict
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent
TARGET = ROOT / "shadow.csv"
HEADER = (
    "dataset seed month loads hits weekday_moves weekday_wins weekday_losses "
    "shift_moves shift_wins shift_losses vetoes missed eligible issued repeated better worse extra_days"
).split()


def require(ok, key):
    if not ok:
        raise ValueError(f"Invalid shadow evidence at {key}")


def read(path):
    with path.open() as source:
        return list(csv.DictReader(source))


def parse(directory, dataset, records):
    groups = defaultdict(dict)
    reference = {}
    for line in (directory / (dataset + ".out")).read_text().splitlines():
        if line.startswith("GATE "):
            _, seed, month, loads, hits, *_ = line.split()
            key = dataset, int(seed), month
            require(key not in reference, key)
            reference[key] = [int(loads), int(hits)]
        if line.startswith("SHADOW "):
            _, policy, seed, month, *fields = line.split()
            key = dataset, int(seed), month
            require(policy not in groups[key], key)
            groups[key][policy] = list(map(int, fields))
    require(reference.keys() == groups.keys(), dataset)
    for key, data in groups.items():
        labels = {"weekday", "shift", "veto"}
        require(set(data) == labels | ({"short"} if key[1] == 212 else set()), key)
        require(all(data[label][:2] == reference[key] for label in labels), key)
        records[key] = (
            reference[key]
            + data["weekday"][2:]
            + data["shift"][2:]
            + data["veto"][2:]
            + data.get("short", [0] * 6)
        )


def verify(records, old):
    external = {
        ("superuser", s, m)
        for s in range(212, 232)
        for m in "2015-09 2015-10 2015-11 2015-12 2016-01 2016-02".split()
    }
    require(len(old) == 2040 and set(records) == set(old) | external, "panel coverage")
    eligible = {
        (r["dataset"], r["month"]): int(r["eligible"])
        for r in read(ROOT / "windows.csv")
    }
    totals = defaultdict(lambda: [0] * 16)
    for key, values in records.items():
        name, seed, month = key
        (
            n,
            hits,
            wm,
            wg,
            wl,
            sm,
            sg,
            sl,
            veto,
            lost,
            cases,
            issued,
            repeat,
            better,
            worse,
            days,
        ) = values
        if key in old:
            require(values[:2] == old[key], key)
            if seed == 212:
                require(cases == eligible[name, month], key)
        require(0 <= hits <= n, key)
        for moved, win, loss in ((wm, wg, wl), (sm, sg, sl)):
            require(
                0 <= win <= n - hits and 0 <= loss <= hits and win + loss <= moved <= n,
                key,
            )
        require(0 <= lost <= hits and 0 <= veto - lost <= n - hits, key)
        require(seed == 212 or not any(values[10:]), key)
        require(0 <= repeat <= issued <= cases and abs(days) <= 2 * issued, key)
        require(0 <= better <= issued - repeat and 0 <= worse <= repeat, key)
        row = totals[name == "superuser", seed]
        for i, v in enumerate(values):
            row[i] += v
    expected = {
        False: [
            9510,
            7200,
            302,
            13,
            115,
            69,
            4,
            19,
            59,
            35,
            5973,
            978,
            129,
            25,
            14,
            112,
        ],
        True: [575, 463, 8, 1, 2, 2, 0, 0, 1, 0, 1321, 203, 11, 2, 2, 21],
    }
    ranges = {
        False: [(-104, -98), (-16, -13), (-15, -11)],
        True: [(-1, -1), (0, 0), (1, 1)],
    }
    for held in (False, True):
        runs = [totals[held, s] for s in range(212, 232)]
        require(runs[0] == expected[held], "seed 212 totals")
        observed = []
        print("superuser" if held else "development", "seed 212", *runs[0])
        for name, a, b, weight in (
            ("weekday", 3, 4, 1),
            ("shift", 6, 7, 1),
            ("veto", 8, 9, 2),
        ):
            effects = [row[a] - weight * row[b] for row in runs]
            observed.append((min(effects), max(effects)))
            print(name, "net", effects[0], "range", min(effects), max(effects))
        require(observed == ranges[held], "order sensitivity")


def main(args):
    require(len(args) <= 1, "expected optional replay directory")
    old = {
        (r["dataset"], int(r["seed"]), r["month"]): [int(r["loads"]), int(r["regular"])]
        for r in read(ROOT / "gate.csv")
    }
    records = {}
    if args:
        for name in sorted({key[0] for key in old} | {"superuser"}):
            parse(Path(args[0]), name, records)
    else:
        with TARGET.open() as source:
            rows = csv.reader(source)
            require(next(rows) == HEADER, "header")
            for name, seed, month, *values in rows:
                key = name, int(seed), month
                require(key not in records, key)
                records[key] = list(map(int, values))
    verify(records, old)
    if args:
        with TARGET.open("w", newline="") as target:
            writer = csv.writer(target, lineterminator="\n")
            writer.writerow(HEADER)
            for key in sorted(records):
                writer.writerow((*key, *records[key]))


if __name__ == "__main__":
    main(sys.argv[1:])
