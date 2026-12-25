"""Compare fixed and adaptive window margins on locked diagnostic logs."""

from collections import Counter
from pathlib import Path
import sys

from peak_replay import ALL
from risk_plan import choose, peak, proposal
from transfer import audit, baseline, load, month_length, require, stable

FRESH = ["houston", "nyc23"]
POLICIES = ["paired", "risk", "adaptive", "guarded"]
FIELDS = "loads hits days moved wins losses zero one two".split()


def replay(folder, totals, monthly):
    print("panel", "seed", "policy", *FIELDS, sep=",", file=totals)
    print("panel", "seed", "month", "policy", *FIELDS, sep=",", file=monthly)
    for name in ALL + FRESH:
        groups = {}
        for seed, month, cases in load(folder, name, extra=True):
            last = month_length(month)
            inputs = [(c, h) for _, c, h, _ in cases]
            base = [p[0] for p in baseline(inputs, last)]
            cap = peak(base)
            old = stable(inputs, base, last)
            if peak(old) > cap:
                old = base
            fixed, _ = proposal(inputs, base, last)
            plans = [
                (old, 2 if old != base else 0),
                (fixed, 2 if fixed != base else 0),
                choose(inputs, base, last),
                choose(inputs, base, last, True),
            ]
            actual = [y for _, _, _, y in cases]
            require(all(0 <= d <= last for d in actual), "outcome")
            hits = sum(a <= d <= b for (a, b), d in zip(base, actual))
            days = sum(b - a + 1 for a, b in base)
            for label, (plan, width) in zip(POLICIES, plans):
                moved, added, wins, losses = audit(base, plan, actual, last)
                require(peak(plan) <= cap and moved * width == 2 * added, "budget")
                values = [
                    len(base),
                    hits,
                    days,
                    moved,
                    wins,
                    losses,
                    *(int(width == w) for w in range(3)),
                ]
                groups.setdefault((seed, label), Counter()).update(
                    dict(zip(FIELDS, values))
                )
                if name in FRESH or name == "flights":
                    print(name, seed, month, label, *values, sep=",", file=monthly)
            print(name, month, len(base), width, moved, hits, wins, losses)
            for (c, h), (_, end), y in zip(inputs, plan, actual):
                print(c, ",".join(map(str, h)), end, y)
        for (seed, label), counts in groups.items():
            print(name, seed, label, *(counts[k] for k in FIELDS), sep=",", file=totals)


if __name__ == "__main__":
    with open(sys.argv[2], "w") as totals, open(sys.argv[3], "w") as detail:
        replay(Path(sys.argv[1]), totals, detail)
