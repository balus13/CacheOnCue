"""Generate one fixed-width file for the paired replay. Run from a scratch folder."""

import calendar
import sys
from pathlib import Path
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "optional-ai/training"))
from history import history, month, classic
from invoice import calendar_rows, fit_calendar


def train():
    rng = np.random.default_rng(71493)
    h = history(1137, 50000, stable=True)
    xx, yy = [], []
    for m in range(3, 6):
        x, start, day, _, pool = month(h, m)
        length = calendar.monthrange(2026, m + 1)[1]
        issue = rng.choice([1, 1, 1, 5, 10], len(day))
        ready = issue + rng.choice([0, 0, 0, 1, 2], len(day))
        edit = np.where(
            rng.random(len(day)) < 0.65, rng.integers(1, length + 1, len(day)), 0
        )
        row, due = calendar_rows(x, start, issue, ready, length)
        mask = pool & (x[:, 8] == 0)
        xx.append(row[mask])
        yy.append(((day >= due) & ~((edit > due) & (edit <= day)))[mask])
    return fit_calendar(
        np.concatenate(xx), np.concatenate(yy).astype(int), "calendar.txt"
    )


def generate(seed, n, scenario):
    assert scenario in ("stable", "calendar", "mixed", "miss")
    model = train()
    with open("rows.bin", "wb") as out:
        for k in range(0, n, 100000):
            count = min(n - k, 100000)
            h = history(73000 + k + seed, count, stable=scenario != "mixed")
            b, auto, first, dates = h
            if scenario == "miss":
                # Suppress 15% of visits independently, including in the warm-up.
                dates[
                    np.random.default_rng(41000 + k + seed).random(dates.shape) < 0.15
                ] = 0
            rng = np.random.default_rng(33000 + k + seed)
            record = np.zeros(
                count,
                dtype=[
                    ("source", "u1"),
                    ("days", "u1", 10),
                    ("padding", "u1"),
                    ("schedule", "<f4", (3, 5)),
                ],
            )
            record["source"] = b
            record["days"] = dates.T
            for m in range(10):
                length = calendar.monthrange(2026, m + 1)[1]
                edit = np.where(
                    rng.random(count) < 0.65, rng.integers(1, length + 1, count), 0
                )
                if m >= 3:
                    rng.random(count)  # preserve the archived tie-break stream
                if m < 7:
                    continue
                # Aug 1 is Saturday. Sep 1 includes a simulated closure through day 3.
                # Oct 5 is a delayed issue date. Actual completion gates every policy.
                issue, ready = (
                    [(1, 3), (1, 4), (5, 5)][m - 7]
                    if scenario == "calendar"
                    else (1, 1)
                )
                x, start, _, _, pool = month(h, m)
                row, due = calendar_rows(x, start, issue, ready, length)
                ix = pool & (x[:, 8] == 0)
                scores = np.zeros(count)
                scores[ix] = model.predict_proba(row[ix], thread_count=2)[:, 1]
                base = np.where(ix, classic(x), 0)
                record["schedule"][:, m - 7, :] = np.column_stack(
                    (edit, due, base, scores, np.full(count, ready))
                )
            record.tofile(out)
            if k % 2000000 == 0:
                print(seed, scenario, k, flush=True)


if __name__ == "__main__":
    generate(int(sys.argv[1]), int(sys.argv[2]), sys.argv[3])
