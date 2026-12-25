"""Attribute the same slow requests to stages. Separate marginal p99s are not additive."""

import math

FIELDS = (
    "tail_count",
    "tail_dispatch_ns",
    "tail_worker_ns",
    "tail_http_ns",
    "tail_total_ns",
)


def tail(samples):
    if not samples:
        raise ValueError("No samples")
    n = math.ceil(len(samples) / 100)
    slow = sorted(samples, key=lambda s: s[1], reverse=True)[:n]
    sums = [sum(s[i] for s in slow) for i in (3, 4, 5, 1)]
    if any(min(s[3:6]) < 0 or sum(s[3:6]) != s[1] or sum(s[3:5]) != s[0] for s in slow):
        raise ValueError("Inconsistent request timings")
    return [n, *sums]


def validate(row):
    if not any(field in row for field in FIELDS):
        return None
    n, dispatch, worker, http, total = (int(row[field]) for field in FIELDS)
    if n != math.ceil(int(row["offered"]) / 100) or min(dispatch, worker, http) < 0:
        raise ValueError("Invalid slow request sample")
    if dispatch + worker + http != total or total <= 0:
        raise ValueError("Inconsistent stage totals")
    return n, dispatch, worker, http, total


def summarize(rows):
    values = [validate(r) for r in rows]
    if not any(values):
        return None
    if not all(values):
        raise ValueError("Mixed latency schemas")
    n, dispatch, worker, http, total = map(sum, zip(*values))
    return dict(
        requests=n,
        mean_ms=round(total / n / 1e6, 3),
        share_percent={
            key: round(value * 100 / total, 2)
            for key, value in (
                ("dispatch", dispatch),
                ("worker", worker),
                ("http", http),
            )
        },
    )
