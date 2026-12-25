"""Check the paired control arms and summarize the bounded synthetic replay."""

import csv
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[1]


def read(path):
    with path.open(newline="") as stream:
        return list(csv.DictReader(stream))


def require(condition, label):
    if not condition:
        raise ValueError(label)


def report(data, reference):
    arms = ("SWR", "ADAPTIVE", "BOUNDED")
    keys = {(r["source"], r["arm"]) for r in data}
    require(
        len(data) == 21 and keys == {(str(i), a) for a in arms for i in range(1, 8)},
        "Unpaired results",
    )
    require(
        [r for r in data if r["arm"] != "BOUNDED"]
        == [r for r in reference if r["arm"] in arms],
        "Control drift",
    )
    for r in data:
        if r["arm"] != "BOUNDED":
            continue
        control = next(
            c for c in reference if c["source"] == r["source"] and c["arm"] == "SWR"
        )
        require(
            all(r[k] == control[k] for k in ("push", "seed", "visits", "reads")),
            "Workload",
        )
        require(
            int(r["stale_open"]) == 0 and 0 <= int(r["preloads"]) <= 120000, "Admission"
        )
        require(
            int(r["calls"])
            == sum(int(r[k]) for k in ("foreground", "preloads", "background")),
            "Accounting",
        )
        if r["push"] == "false":
            require(dict(r, arm="SWR") == control, "Unexpected speculative work")
        else:
            require(int(r["stale_reads"]) == 0, "Stale push read")
    print("## Traffic comparison")
    print()
    print(
        "| Policy | Fresh cached opens | Stale opens | Stale reads | Blocking | Preloads | Calls | Largest source-hour |"
    )
    print("|---|---:|---:|---:|---:|---:|---:|---:|")
    for arm in arms:
        group = [r for r in data if r["arm"] == arm]

        def total(key):
            return sum(int(r[key]) for r in group)

        print(
            f"| {arm} | {total('fresh') / total('visits'):.2%} | {total('stale_open'):,} | "
            f"{total('stale_reads'):,} | {total('foreground'):,} | {total('preloads'):,} | "
            f"{total('calls'):,} | {max(int(r['peak_hour']) for r in group):,} |"
        )


if __name__ == "__main__":
    full = sys.argv[1:] == ["--archive"]
    report(
        read(
            root / ("verification/traffic/bounded.csv" if full else "build/bounded.csv")
        ),
        read(
            root
            / "verification/readiness"
            / ("population.csv" if full else "smoke.csv")
        ),
    )
