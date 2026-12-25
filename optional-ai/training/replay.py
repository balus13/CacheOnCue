"""Per-source monthly preparation budgets. Revision head assumed current, checked on every read."""

import numpy as np, csv, calendar
from history import history, month, classic


def replay(n, models, out, months=range(7, 10), batch=100000):
    totals = {}
    for k in range(0, n, batch):
        size = min(batch, n - k)
        h = history(73000 + k, size)
        b, auto, first, dates = h
        rng = np.random.default_rng(33000 + k)
        prior = {name: np.full(size, -999) for name in models}
        base = 0
        for m in range(10):
            length = calendar.monthrange(2026, m + 1)[1]
            day = dates[m]
            seen = day > 0
            edit = np.where(
                rng.random(size) < 0.65, base + rng.integers(1, length + 1, size), -999
            )
            if not m:
                revised = edit
            else:
                revised = np.maximum(revised, edit)
            if m >= 3:
                x, start, day, y, eligible = month(h, m)
                pool = eligible & (x[:, 8] == 0)
                ties = rng.random(size) * 1e-8
                slots = [np.flatnonzero(pool & (b == j)) for j in range(2, 7)]
            for name, predict in models.items():
                prev = prior[name]
                jobs = np.zeros(size, bool)
                if predict is not None and m >= min(months):
                    scores = predict(x).astype("float64") + ties
                    for j, ix in enumerate(slots):
                        limit = int(
                            (b == j + 2).sum() * [0.34, 0.40, 0.40, 0.48, 0.48][j]
                        )
                        if limit and len(ix):
                            cand = ix[
                                np.argpartition(-scores[ix], min(limit, len(ix)) - 1)[
                                    :limit
                                ]
                            ]
                            jobs[cand] = scores[cand] > 0.15
                    jobs &= (~seen) | (day >= start)
                    prev[jobs] = base + start[jobs]
                age = base + day - prev
                hit = (
                    seen
                    & (age >= 0)
                    & (age < (4 if name == "short" else 45))
                    & ~((prev < revised) & (revised <= base + day))
                )
                if m in months:
                    fast = seen & ((b < 2) | hit)
                    counts = np.array(
                        [
                            seen.sum(),
                            fast.sum(),
                            jobs.sum(),
                            (seen & ~hit).sum(),
                            (hit & jobs).sum(),
                            (seen & (first == m)).sum(),
                            (fast & (first == m)).sum(),
                        ]
                    )
                    totals.setdefault(
                        (name, m + 1), np.zeros(len(counts), dtype="int64")
                    )[:] += counts
                prev[seen] = base + day[seen]
                prev[(prev < revised) & (revised <= base + length)] = -999
            base += length
    with open(out, "w") as f:
        w = csv.writer(f)
        w.writerow("arm month visits fast jobs misses used new_visits new_fast".split())
        for key, c in totals.items():
            w.writerow([*key, *c])


if __name__ == "__main__":
    replay(12000000, {"short": None, "durable": None, "classic": classic}, "base.csv")
