"""Describe RC68 losses without passing current outcomes to the allocator."""

from collections import Counter
from pathlib import Path
import sys

from transfer import baseline, load, month_length, stable


def diagnose(folder):
    counts = Counter()
    for seed, month, rows in load(folder, "flights", extra=True):
        if seed != 212:
            continue
        last = month_length(month)
        inputs = [(c, h) for _, c, h, _ in rows]
        base = [x[0] for x in baseline(inputs, last)]
        for (_, c, h, y), (_, end), (_, new) in zip(
            rows, base, stable(inputs, base, last)
        ):
            if end == new:
                continue
            side = "donor" if end > new else "recipient"
            support = sum(min(end, new) < d <= max(end, new) for d in h)
            for field, value in (
                ("support", support),
                ("history", len(h)),
                ("missing", h.count(0)),
                ("center", c),
                ("recent_max", max(h[-6:])),
                ("distinct", len(set(h))),
            ):
                key = side, field, value
                counts[key, 0] += 1
                counts[key, 1] += min(end, new) < y <= max(end, new)
    print("role,field,value,count,changed_hits")
    for key in sorted({k for k, _ in counts}):
        print(*key, counts[key, 0], counts[key, 1], sep=",")


if __name__ == "__main__":
    diagnose(Path(sys.argv[1]))
