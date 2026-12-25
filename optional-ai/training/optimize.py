"""Paired diagnostic, skip loads backed by still valid versioned snapshots."""

from history import *
from train import fit
import sys, csv, pathlib

models = fit(*sample(history(1137, 50000), range(3, 6)), pathlib.Path(sys.argv[1]))
h = history(55336, 500000)
b, auto, first, dates = h
rng = np.random.default_rng(517)
with open("ablation.csv", "w") as f:
    w = csv.writer(f)
    w.writerow("month model skip visits fast jobs loads head_checks max_day".split())
    for m in range(7, 10):
        x, start, day, y, eligible = month(h, m)
        edit = np.where(
            rng.random(len(day)) < 0.65,
            rng.integers(1, calendar.monthrange(2026, m + 1)[1] + 1, len(day)),
            99,
        )
        age = calendar.monthrange(2026, m)[1] - dates[m - 1]
        held = (dates[m - 1] > 0) & (rng.random(len(day)) < 0.68)
        valid = held & (age + day < 45) & (edit > day)
        # No label enters ranking. A comparison is made at the scheduled instant.
        can_skip = held & (age + start + 3 < 45) & (edit > start)
        seen = day > 0
        tie = rng.random(len(b)) * 1e-9
        for name, fn in {"classic": classic, "cat": models["cat"]}.items():
            p = fn(x).astype(float) + tie
            selected = np.zeros(len(day), bool)
            for j in range(2, 7):
                ix = np.where((b == j) & eligible & (x[:, 8] == 0) & (p > 0.15))[0]
                budget = int((b == j).sum() * [0.34, 0.40, 0.40, 0.48, 0.48][j - 2])
                selected[ix[np.argsort(-p[ix])[:budget]]] = True
            selected &= (~seen) | (day >= start)
            for skip in [False, True]:
                jobs = selected & ~(skip & can_skip)
                served = seen & (
                    valid | (jobs & (day >= start) & ((edit <= start) | (edit > day)))
                )
                demand = seen & ~served
                peak = np.bincount(
                    np.r_[32 * b[jobs] + start[jobs], 32 * b[demand] + day[demand]]
                ).max()
                w.writerow(
                    [
                        m + 1,
                        name,
                        int(skip),
                        seen.sum(),
                        (seen & ((b < 2) | served)).sum(),
                        jobs.sum(),
                        jobs.sum() + demand.sum(),
                        seen.sum() + skip * selected.sum(),
                        peak,
                    ]
                )
