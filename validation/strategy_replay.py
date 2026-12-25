"""Walk-forward comparison, separate state per panel and selection order."""

from collections import Counter
from pathlib import Path
import sys

from peak_replay import ALL
from risk_replay import FRESH
from risk_plan import choose, peak
from transfer import audit, baseline, load, month_length, require, stable

RESERVED = ["atl", "den", "stack5"]
PANELS = ALL + FRESH + RESERVED
FIELDS = "panel seed month size hits pattern complete paired adaptive choice drift selected".split()


def profile(inputs):
    n = len(inputs)
    complete = sum(len(h) >= 6 and 0 not in h[-6:] for _, h in inputs)
    days = Counter(c for c, _ in inputs)
    bins = [sum(days[d] for d in range(i, i + 7)) for i in range(1, 32, 7)]
    kind = (
        "SMALL"
        if n < 20
        else "IRREGULAR"
        if complete * 2 < n
        else "CONCENTRATED"
        if max(days.values()) * 2 > n
        else "REGULAR"
    )
    return kind, n, complete, bins


def select(current, past):
    kind, n, complete, bins = current
    if n < 20 or len(past) != 3 or any(x[0][1] < 20 for x in past):
        return "BASELINE", False
    total = sum(x[0][1] for x in past)
    old = sum(x[0][2] for x in past)
    distance = sum(
        abs(v * total - n * sum(x[0][3][i] for x in past)) for i, v in enumerate(bins)
    )
    drift = (
        abs(complete * total - n * old) * 4 >= n * total or distance * 2 >= n * total
    )
    choice, best = "BASELINE", 0
    for mode in ("ADAPTIVE", "PAIRED"):
        if kind == "IRREGULAR" and mode == "PAIRED":
            continue
        gains = [x[1][mode] for x in past]
        if gains[-1] >= 0 and sum(g > 0 for g in gains) >= 2 and sum(gains) > best:
            choice, best = mode, sum(gains)
    return choice, drift


def evaluate(folder, output):
    print(*FIELDS, sep=",", file=output)
    for name in PANELS:
        histories = {}
        for seed, month, cases in load(folder, name, extra=True):
            past = histories.setdefault(seed, [])
            inputs = [(c, h) for _, c, h, _ in cases]
            current = profile(inputs)
            choice, drift = select(current, past[-3:])
            selected = "BASELINE" if drift else choice
            last = month_length(month)
            base = [x[0] for x in baseline(inputs, last)]
            paired = stable(inputs, base, last)
            if peak(paired) > peak(base):
                paired = base
            adaptive, width = choose(inputs, base, last)
            actual = [y for _, _, _, y in cases]
            require(all(0 <= y <= last for y in actual), "invalid event")
            hits = sum(a <= y <= b for (a, b), y in zip(base, actual))
            scores = {"BASELINE": 0}
            checks = []
            for label, plan in (("PAIRED", paired), ("ADAPTIVE", adaptive)):
                moved, _, won, lost = audit(base, plan, actual, last)
                require(peak(plan) <= peak(base), label)
                scores[label] = won - lost
                checks.extend((won, lost))
            kind, n, complete, _ = current
            print(
                name,
                seed,
                month,
                n,
                hits,
                kind,
                complete,
                scores["PAIRED"],
                scores["ADAPTIVE"],
                choice,
                int(drift),
                selected,
                sep=",",
                file=output,
            )
            print(
                name,
                seed,
                month,
                n,
                hits,
                kind,
                complete,
                choice,
                int(drift),
                selected,
                hits + scores[selected],
                width,
                moved,
                *checks,
            )
            for (center, history), y, (_, end) in zip(inputs, actual, adaptive):
                print(center, ",".join(map(str, history)), y, end)
            past.append((current, scores))


if __name__ == "__main__":
    with open(sys.argv[2], "w") as target:
        evaluate(Path(sys.argv[1]), target)
