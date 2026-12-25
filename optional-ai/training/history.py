"""Synthetic longitudinal validation. No customer identifiers, labels or future dates in X."""

import numpy as np
import calendar

FEATURES = "coverage spread since_last trend latest_day source_latency automatic active_last cold offset".split()


def history(seed, n, *, stable=False):
    rng = np.random.default_rng(seed)
    group = rng.choice(
        6,
        n,
        p=[0.70, 0.15, 0.05, 0.05, 0.03, 0.02]
        if stable
        else [0.50, 0.15, 0.10, 0.10, 0.10, 0.05],
    )
    origin = rng.integers(0, 7, n)
    anchor = rng.integers(1, 29, n)
    drift = rng.choice([-1, 1], n)
    first = np.where(group == 5, rng.integers(3, 10, n), 0)
    dates = []
    for m in range(10):
        length = calendar.monthrange(2026, m + 1)[1]
        regular = (
            anchor + np.where(group == 1, drift * (m - 4), 0) + rng.integers(-2, 3, n)
        )
        day = np.where(
            group < 2, regular.clip(1, length), rng.integers(1, length + 1, n)
        )
        attends = rng.random(n) < np.array([0.95, 0.9, 0.7, 0.35, 0.5, 0.6])[group]
        dates.append(np.where(attends & (first <= m), day, 0))
    return origin, group == 3, first, np.array(dates)


def features(days, b, auto):
    a, c, d = days
    count = (days > 0).sum(0)
    low = np.where(days > 0, days, 32).min(0)
    span = np.maximum(0, days.max(0) - low)
    center = np.maximum(1, (days.sum(0) + count // 2) // count.clip(1))
    latest = np.where(d > 0, d, np.where(c > 0, c, a))
    since = np.where(d > 0, 1, np.where(c > 0, 2, np.where(a > 0, 3, 4)))
    trend = np.where((a > 0) & (d > 0), d - a, 0)
    ms = np.array([520, 820, 1120, 1620, 2120, 3120, 5120])[b]
    start = (center - 1).clip(1, 31)
    x = np.column_stack(
        [
            count / 3,
            span / 30,
            since / 4,
            trend / 30,
            latest / 31,
            ms / 5120,
            auto,
            d > 0,
            count == 0,
            (latest - center) / 30,
        ]
    ).astype("float32")
    return x, start


def month(h, m):
    b, auto, first, dates = h
    x, start = features(dates[m - 3 : m], b, auto)
    start = start.clip(1, calendar.monthrange(2026, m + 1)[1])
    day = dates[m]
    return x, start, day, (day >= start) & (day < start + 4), (first <= m) & (b >= 2)


def sample(h, months):
    xs = []
    ys = []
    for m in months:
        x, _, _, y, mask = month(h, m)
        xs.append(x[mask])
        ys.append(y[mask])
    return np.concatenate(xs), np.concatenate(ys).astype("int64")


def classic(x):
    return np.where(
        (x[:, 0] == 1) & (x[:, 1] <= 7 / 30) & (x[:, 6] == 0),
        0.63 - 0.75 * x[:, 1],
        0.05,
    )
