"""Replay-only width transfers. Plans use inclusive (start, end) pairs."""

from collections import Counter
from pathlib import Path
import sys

from budget_replay import baseline, resize
from forecast_audit import DEVELOPMENT, load, month_length, require

PANELS = DEVELOPMENT + ["superuser", "wiki", "titles", "stack"]


def endpoints(inputs, plans, last, width):
    donors, takers = [], []
    for i, ((center, history), (start, end)) in enumerate(zip(inputs, plans)):
        days = tuple(history)
        recent = days[-6:]
        if len(recent) == 6 and all(start <= d <= end - 3 for d in recent):
            risk = sum(end - width < d <= end for d in days)
            donors.append(((risk / len(days), max(recent), center, days), i))
        elif end + width <= last:
            gain = sum(end < d <= end + width for d in days)
            if gain:
                takers.append(((-gain / len(days), center, days), i))
    return sorted(donors), sorted(takers)


def whole_prefix(left, right):
    # Never select only part of an indistinguishable tie group on either side.
    n = min(len(left), len(right))
    while n and any(
        n < len(side) and side[n - 1][0] == side[n][0] for side in (left, right)
    ):
        n -= 1
    return n


def stable(inputs, plans, last, width=2):
    donors, takers = endpoints(inputs, plans, last, width)
    n = whole_prefix(donors, takers)
    result = plans.copy()
    for side, delta in ((donors, -width), (takers, width)):
        for _, index in side[:n]:
            start, end = plans[index]
            result[index] = start, end + delta
    return result


def adaptive(inputs, plans, last):
    # All history lengths 1..12 divide 27720. Integer sums keep ties exact.
    best, gain = plans, 0
    for width in (1, 2):
        proposal = stable(inputs, plans, last, width)
        total = 0
        for (_, days), (_, before), (_, after) in zip(inputs, plans, proposal):
            require(1 <= len(days) <= 12, "history length")
            if before != after:
                total += sum(int(d <= after) - int(d <= before) for d in days) * (
                    27720 // len(days)
                )
        if total > gain:
            best, gain = proposal, total
    return best


def audit(base, candidate, actual, last):
    require(len(base) == len(candidate) == len(actual), "key count")
    delta = wins = losses = moves = days = 0
    for (a, b), (c, d), y in zip(base, candidate, actual):
        require(1 <= a == c <= d <= last and abs(b - d) <= 2, "interval")
        delta += d - b
        moves += b != d
        days += max(0, d - b)
        wins += b < y <= d
        losses += d < y <= b
    require(delta == 0, "exposure")
    return moves, days, wins, losses


class Guard:
    def __init__(self):
        self.previous = None
        self.gains = []

    def enabled(self, seed, month):
        year, m = map(int, month.split("-"))
        index = year * 12 + m
        if self.previous != (seed, index - 1):
            self.gains.clear()
        self.previous = seed, index
        return sum(self.gains) > 0 and self.gains[-1] >= 0

    def close(self, gain):
        self.gains = self.gains[-2:] + [gain]


def experiment(folder, name, trace):
    guard = Guard()
    for seed, month, cases in load(folder, name):
        inputs = [(c, h) for _, c, h, _ in cases]
        actual = [y for _, _, _, y in cases]
        last = month_length(month)
        original = baseline(inputs, last)
        base = [p[0] for p in original]
        old = [p[0] for p in resize(inputs, original, last)]
        rev = [p[0] for p in resize(inputs[::-1], original[::-1], last)][::-1]
        fixed = stable(inputs, base, last)
        require(fixed == stable(inputs[::-1], base[::-1], last)[::-1], "permutation")
        flex = adaptive(inputs, base, last)
        require(
            flex == adaptive(inputs[::-1], base[::-1], last)[::-1], "adaptive order"
        )
        enabled = guard.enabled(seed, month)
        shadow = audit(base, flex, actual, last)
        guard.close(shadow[2] - shadow[3])
        print(name, seed, month, int(enabled), *shadow, sep=",", file=trace)
        yield (
            seed,
            month,
            len(base),
            sum(a <= y <= b for (a, b), y in zip(base, actual)),
            sum(b - a + 1 for a, b in base),
            sum(x != y for x, y in zip(old, rev)),
            {
                "rc52": audit(base, old, actual, last),
                "adaptive": shadow,
                "guarded": shadow if enabled else (0, 0, 0, 0),
                "stable": audit(base, fixed, actual, last),
            },
        )


def report(folder, names, trace):
    print("dataset,seed,month,enabled,moved,days,wins,losses", file=trace)
    print(
        "dataset,seed,policy,loads,hits,exposure,reversed_changes,moved,days,wins,losses"
    )
    for name in names:
        groups = {}
        for seed, _, n, hits, exposure, changes, trials in experiment(
            folder, name, trace
        ):
            for label, values in trials.items():
                total = groups.setdefault((seed, label), Counter())
                total.update(dict(enumerate((n, hits, exposure, changes, *values))))
        for (seed, label), counts in groups.items():
            print(name, seed, label, *(counts[k] for k in range(8)), sep=",")


if __name__ == "__main__":
    with open(sys.argv[2] if len(sys.argv) > 2 else "/dev/null", "w") as trace:
        report(Path(sys.argv[1]), PANELS, trace)
