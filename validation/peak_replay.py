"""Verify calendar concurrency by direct counting, independent of the JVM sweep."""

from collections import Counter
from pathlib import Path
import sys

from transfer import PANELS, audit, baseline, load, month_length, require, stable

NEW = ["flights", "alpha", "otc"]
ALL = PANELS + ["stack1", "stack2", "stack3", "stack4"] + NEW
FIELDS = "loads hits days moves wins losses fallback capped_wins capped_losses".split()


def replay(folder, totals, detail):
    print("panel", "seed", *FIELDS, sep=",", file=totals)
    print(
        "panel", "seed", "month", "peak", "proposed_peak", *FIELDS, sep=",", file=detail
    )
    for name in ALL:
        groups = {}
        for seed, month, rows in load(folder, name, extra=True):
            last = month_length(month)
            inputs = [(c, h) for _, c, h, _ in rows]
            actual = [y for _, _, _, y in rows]
            require(all(0 <= y <= last for y in actual), "outcome")
            original = [p[0] for p in baseline(inputs, last)]
            proposal = stable(inputs, original, last)
            moves, _, wins, losses = audit(original, proposal, actual, last)
            occupied = lambda plan: [
                sum(a <= d <= b for a, b in plan) for d in range(1, last + 1)
            ]
            before, after = occupied(original), occupied(proposal)
            peak, proposed = max(before), max(after)
            fallback = proposed > peak
            chosen = original if fallback else proposal
            hits = sum(a <= y <= b for (a, b), y in zip(original, actual))
            _, _, cw, cl = audit(original, chosen, actual, last)
            values = (
                len(rows),
                hits,
                sum(before),
                moves,
                wins,
                losses,
                int(fallback),
                cw,
                cl,
            )
            groups.setdefault(seed, Counter()).update(dict(zip(FIELDS, values)))
            if name in NEW:
                print(name, seed, month, peak, proposed, *values, sep=",", file=detail)
            print(name, seed, month, peak, proposed, len(rows), hits, cw, cl)
            print(*(before if fallback else after))
            for (c, h), (a, b), y in zip(inputs, chosen, actual):
                print(c, ",".join(map(str, h)), a, b, y)
        for seed, counts in groups.items():
            print(name, seed, *(counts[k] for k in FIELDS), sep=",", file=totals)


if __name__ == "__main__":
    with open(sys.argv[2], "w") as scores, open(sys.argv[3], "w") as detail:
        replay(Path(sys.argv[1]), scores, detail)
