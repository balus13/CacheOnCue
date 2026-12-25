"""Paired, synthetic whole-screen comparisons. No changes to deployed scheduling."""

import csv
import sys
import tempfile
from pathlib import Path

import numpy as np
from generate import calendar_rows, classic, history, month, train

LATENCY = [520, 820, 1120, 1620, 2120, 3120, 5120]
BUDGET = [0, 0, 34, 40, 40, 48, 48]
POLICIES = ("classic", "calendar", "adaptive", "expiry")
LENGTHS = [31, 28, 31, 30, 31, 30, 31, 31, 30, 31]
SEEDS = (300001, 400001, 500001)


def claims(score, due, eligible, visits, limit, length, slot):
    """One ranked queue. Claims precede today's visits. Only earlier visits cancel jobs."""
    order = np.argsort(-score, kind="stable")
    order = order[eligible[order]]
    jobs = np.zeros(len(score), dtype=int)
    used = 0
    for d in range(1, length + 1):
        count = min(4 * slot, limit * min(d, 22) // 22 - used)
        if count <= 0:
            continue
        order = order[(visits[order] == 0) | (visits[order] >= d)]
        take = order[due[order] <= d][:count]
        jobs[take] = d
        used += len(take)
        order = order[jobs[order] == 0]
    if used != limit or np.any((jobs > 0) & (jobs < due)):
        raise ValueError(("Unmatched preparation budget", used, limit))
    return jobs


def masks(links, hits, fresh):
    return (np.all(~links | hits, axis=0), np.all(~links | fresh, axis=0))


def simulate(model, seed, case, n):
    rng = np.random.default_rng(seed + 700000)
    primary, _, first, days = h = history(seed, n, stable=case != "mixed")
    if case == "season":
        # Some August vacations, September closures and a persistent pay-date shift.
        days[7, rng.random(n) < 0.20] = 0
        shift = rng.random(n) < 0.25
        for m in (8, 9):
            mask = shift & (days[m] != 0)
            days[m, mask] = np.minimum(days[m, mask] + 5, LENGTHS[m])
    # Each screen uses its primary and the next two or six sources cyclically.
    rank = (np.arange(7)[:, None] - primary) % 7
    last = np.full(n, -999)
    base = -sum(LENGTHS[:7])
    for m in range(7):
        last = np.where(days[m] > 0, base + days[m], last)
        base += LENGTHS[m]
    saved = np.tile(last, (len(POLICIES), 7, 1))
    for m in range(7, 10):
        length = LENGTHS[m]
        x, start, day, _, _ = month(h, m)
        opens = day > 0
        prior = days[m - 3 : m]
        irregular = ((prior > 0).sum(0) < 3) | (np.ptp(prior, axis=0) > 7)
        eligible = (first <= m) & (x[:, 8] == 0)
        hits = np.zeros_like(saved, dtype=bool)
        fresh = np.zeros_like(hits)
        preps = np.zeros_like(saved, dtype=bool)
        loads = np.zeros_like(hits)
        for b, ms in enumerate(LATENCY):
            ready = 4 if case == "season" and m == 8 else 1
            edit = np.where(rng.random(n) < 0.65, rng.integers(1, length + 1, n), 0)
            x[:, 5] = ms / 5120
            row, due = calendar_rows(x, start, 1, ready, length)
            ai = (
                model.predict_proba(row, thread_count=2)[:, 1]
                if BUDGET[b]
                else np.zeros(n)
            )
            for p, policy in enumerate(POLICIES):
                archive = saved[p, b]
                score = classic(x) if policy == "classic" else ai.copy()
                target = np.minimum(due + 1, length)
                if policy in ("adaptive", "expiry"):
                    target = np.where(irregular, due, target)
                    risk = (archive != -999) & (base + target - archive >= 75)
                    score += 0.30 * (irregular & risk)
                    if policy == "expiry":
                        target = np.where(
                            risk,
                            np.maximum(ready, np.minimum(target, archive + 89 - base)),
                            target,
                        )
                        score += 0.50 * risk
                job = (
                    claims(
                        score,
                        target,
                        eligible,
                        day,
                        n * BUDGET[b] // 100,
                        length,
                        max(1, 7 * n // 800),
                    )
                    if BUDGET[b]
                    else np.zeros(n, dtype=int)
                )
                prepared = job > 0
                archive[prepared] = base + job[prepared]
                hit = base + day - archive < 90
                valid = (
                    hit & (archive >= base + ready) & ~((edit > job) & (edit <= day))
                )
                elapsed = (
                    np.where(hit, np.where(prepared, 130, 570), 0) + 20 + (~valid) * ms
                )
                hits[p, b] = hit & opens
                fresh[p, b] = (elapsed < 1000) & opens
                preps[p, b] = prepared
                loads[p, b] = ~valid & opens
                archive[opens] = base + day[opens]
        for width in (1, 3, 7):
            links = rank < width
            for p, name in enumerate(POLICIES):
                whole, current = masks(links, hits[p], fresh[p])
                yield (
                    case,
                    seed,
                    m + 1,
                    width,
                    name,
                    opens.sum(),
                    whole.sum(),
                    current.sum(),
                    (opens & irregular).sum(),
                    (whole & irregular).sum(),
                    preps[p].sum(),
                    loads[p].sum(),
                )
        base += length


if __name__ == "__main__":
    import os

    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow(
        "case seed month sources policy opens snapshots fresh irregular irregular_hits prep reads".split()
    )
    with tempfile.TemporaryDirectory() as tmp:
        cwd = Path.cwd()
        try:
            os.chdir(tmp)
            model = train()
        finally:
            os.chdir(cwd)
    for case in ("stable", "mixed", "season"):
        for seed in SEEDS:
            writer.writerows(simulate(model, seed, case, 100000))
            print("done", case, seed, file=sys.stderr)
