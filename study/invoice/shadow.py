"""Validate paired budgets and produce weighted rates. Run with Python 3."""

import csv
from pathlib import Path

root = Path(__file__).resolve().parent
cases = ["mixed0", "miss0", "calendar0", "stable0", "stable100000000"]


def read(path):
    with path.open() as f:
        return list(csv.DictReader(f))


def summarize(case, path):
    fields = (
        "visits",
        "snapshots",
        "fresh",
        "prep",
        "reads",
        "first_three",
        "extra_snapshots",
    )
    historical = read(root / "results" / (case + ".csv"))
    key = lambda r: (r["month"], r["source"])
    control = {key(r): r for r in historical if r["policy"] == "3"}
    rows = read(path)
    if len(control) != 21 or len(rows) != 21 * len(policies):
        raise ValueError("Unexpected number of rows")
    for p in policies:
        group = [r for r in rows if r["policy"] == str(p)]
        if {key(r) for r in group} != control.keys():
            raise ValueError("Missing source or month")
        for r in group:
            base = control[key(r)]
            compare = base.keys() if p == 3 else ("visits", "prep")
            if any(r[k] != base[k] for k in compare):
                raise ValueError((case, p, key(r), "pairing mismatch"))
            limit = 15000 if case.startswith("stable") else 1500
            if not 0 <= int(r["peak_hour"]) <= limit:
                raise ValueError("Slot overflow")
            if p not in (5, 6) and int(r["extra_snapshots"]):
                raise ValueError("Retention overflow")
        v, s, f, jobs, reads, early, extra = [
            sum(int(r[k]) for r in group) for k in fields
        ]
        yield [
            case,
            p,
            v,
            f"{100 * s / v:.5f}",
            f"{100 * f / v:.5f}",
            jobs,
            jobs + reads,
            early,
            max(int(r["peak_day"]) for r in group),
            extra,
        ]


if __name__ == "__main__":
    import sys

    policies = range(3, 11)
    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow(
        "case policy visits snapshot_pct fresh_pct prep calls first_three peak_day extra".split()
    )
    for name in cases:
        writer.writerows(summarize(name, root / "shadow" / (name + ".csv")))
