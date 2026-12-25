"""Audit coverage, no-lookahead decisions and RC80 agreement without raw logs."""

from collections import Counter, defaultdict
from datetime import date

from forecast_audit import require, tables
from strategy_replay import PANELS, RESERVED


def check(rows):
    groups = defaultdict(dict)
    totals = defaultdict(Counter)
    expected = {(p, s) for p in PANELS for s in range(212, 232)}
    for r in rows:
        key = r["panel"], int(r["seed"])
        month = date.fromisoformat(r["month"] + "-01")
        period = month.year * 12 + month.month - 1
        require(key in expected and period not in groups[key], key)
        n, h, complete, p, a, drift = (
            int(r[k])
            for k in ("size", "hits", "complete", "paired", "adaptive", "drift")
        )
        require(
            0 <= h <= n and 0 <= complete <= n and 0 <= h + p <= n and 0 <= h + a <= n,
            key,
        )
        kinds = (
            {"SMALL"}
            if n < 20
            else {"IRREGULAR"}
            if complete * 2 < n
            else {"CONCENTRATED", "REGULAR"}
        )
        require(r["pattern"] in kinds and drift in (0, 1), key)
        groups[key][period] = r
        totals[key].update(loads=n, hits=h, paired=p, adaptive=a)
    require(set(groups) == expected and len(groups) == 660, "panel inventory")
    for r in tables("risk-totals.csv"):
        if r["policy"] in ("paired", "adaptive"):
            key = r["panel"], int(r["seed"])
            t = totals[key]
            require(
                (t["loads"], t["hits"], t[r["policy"]])
                == (int(r["loads"]), int(r["hits"]), int(r["wins"]) - int(r["losses"])),
                key,
            )
    for key, records in groups.items():
        start = min(records)
        require(set(records) == set(range(start, start + 6)), key)
        if key[0] in RESERVED:
            require(
                start == (2015 * 12 + 8 if key[0] == "stack5" else 2019 * 12 + 6), key
            )
        for i in range(start, start + 6):
            r = records[i]
            choices = [(0, 0, "BASELINE")]
            if i >= start + 3 and all(
                records[j]["pattern"] != "SMALL" for j in range(i - 3, i + 1)
            ):
                for label in ("paired", "adaptive"):
                    if label == "paired" and r["pattern"] == "IRREGULAR":
                        continue
                    history = [int(records[j][label]) for j in range(i - 3, i)]
                    if history[-1] >= 0 and sum(history) > 0 and sorted(history)[1] > 0:
                        choices.append(
                            (sum(history), int(label == "adaptive"), label.upper())
                        )
            else:
                require(r["drift"] == "0", key)
            choice = max(choices)[2]
            selected = "BASELINE" if int(r["drift"]) else choice
            require(r["choice"] == choice and r["selected"] == selected, (key, i))
            if selected != "BASELINE":
                totals[key]["net"] += int(r[selected.lower()])
    for seed in range(212, 232):
        require(
            totals["atl", seed]["net"] > 0
            and totals["den", seed]["net"] <= 0
            and totals["stack5", seed]["net"] == 0,
            seed,
        )


if __name__ == "__main__":
    check(tables("strategy.csv"))
    print(
        "PASS 3960 chronological decisions and RC80 scores. Adoption threshold missed."
    )
