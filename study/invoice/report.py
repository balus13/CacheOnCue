"""Validate budgets and print aggregate ratios of counts, never averages of rates."""

import csv
import sys
from pathlib import Path


def summarize(path):
    with path.open() as f:
        rows = [{k: int(v) for k, v in r.items()} for r in csv.DictReader(f)]
    keys = {(r["policy"], r["month"], r["source"]) for r in rows}
    expected = {(p, m, s) for p in range(4) for m in range(8, 11) for s in range(1, 8)}
    if len(rows) != len(expected) or keys != expected:
        raise ValueError("Incomplete study")
    for m, s in {(m, s) for _, m, s in keys}:
        group = [r for r in rows if (r["month"], r["source"]) == (m, s)]
        if len({(r["visits"], r["prep"]) for r in group}) != 1:
            raise ValueError("Unpaired visits or preparations")
    for policy in range(4):
        block = [r for r in rows if r["policy"] == policy]

        def total(k):
            return sum(r[k] for r in block)

        count = total("visits")
        yield [
            path.stem,
            policy,
            count,
            *(
                f"{100 * total(k) / count:.5f}"
                for k in ["snapshots", "display", "fresh", "prior_bill"]
            ),
            total("prep"),
            total("reads") + total("prep"),
            max(r["peak_day"] for r in block),
            max(r["peak_hour"] for r in block),
            total("new_visits"),
        ]


if __name__ == "__main__":
    out = csv.writer(sys.stdout, lineterminator="\n")
    out.writerow(
        "case policy visits snapshot_pct display_pct fresh_pct prior_bill_pct prep loads peak_day peak_hour first_observed".split()
    )
    for name in sys.argv[1:]:
        out.writerows(summarize(Path(name)))
