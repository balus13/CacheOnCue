"""Budgeted alternatives for the RC50 diagnostic logs. No changes to the SDK."""

from collections import Counter
from time import perf_counter_ns
from math import exp, log
from pathlib import Path
import sys

from forecast_audit import DEVELOPMENT, load, month_length, require


def absence(days):
    """Beta(1,1) posterior mean for months without an observed event."""
    return (days.count(0) + 1) / (len(days) + 2)


def baseline(inputs, last):
    return [((max(1, c - 3), min(last, c + 3)),) for c, _ in inputs]


def skip(inputs, base):
    return [
        () if absence(days) >= 0.5 else plan for (_, days), plan in zip(inputs, base)
    ]


def score(plans, outcomes, last):
    require(len(plans) == len(outcomes), "missing prediction")
    counts = Counter()
    for plan, y in zip(plans, outcomes):
        previous = -1
        require(0 <= y <= last, "invalid outcome")
        for start, end in plan:
            require(
                1 <= start <= end <= last and start > previous + 1,
                "overlapping or invalid windows",
            )
            counts["loads"] += 1
            counts["days"] += end - start + 1
            counts["hits"] += start <= y <= end
            previous = end
        counts["split"] += len(plan) > 1
    return counts


def resize(inputs, base, last):
    # Exchange two days only between distinct keys in the same month.
    donors, recipients = [], []
    for i, ((_, days), ((start, end),)) in enumerate(zip(inputs, base)):
        recent = days[-6:]
        if len(recent) == 6 and all(start <= d <= end - 3 for d in recent):
            donors.append(i)
        elif end + 2 <= last:
            count = sum(end < d <= end + 2 for d in days)
            if count:
                recipients.append((-count / len(days), i))
    result = base.copy()
    for donor, (_, recipient) in zip(donors, sorted(recipients)):
        a, b = base[donor][0]
        c, d = base[recipient][0]
        result[donor] = ((a, b - 2),)
        result[recipient] = ((c, d + 2),)
    return result


def second_window(days, start, end, last):
    # Restrict the extra interval to three days separated by at least one day.
    counts = Counter()
    for day in days:
        for a in range(max(1, day - 2), min(day, last - 2) + 1):
            if a + 3 < start or a > end + 1:
                counts[a] += 1
    if not counts:
        return None
    a = min(counts, key=lambda d: (-counts[d], d))
    return (counts[a], (a, a + 2)) if counts[a] >= 2 else None


def multiple(inputs, base, last):
    offers, prices = [], []
    for i, ((_, days), ((start, end),)) in enumerate(zip(inputs, base)):
        observed = sum(start <= d <= end for d in days)
        extra = second_window(days, start, end, last)
        # Require evidence for both dates. A key can fill only one role.
        if extra and observed >= 2:
            count, window = extra
            offers.append((-(count + 1) / (len(days) + 2), i, window))
        else:
            prices.append(((observed + 1) / (len(days) + 2), i))
    result = base.copy()
    for (negative, i, window), (cost, j) in zip(sorted(offers), sorted(prices)):
        if -negative <= cost:
            break
        result[i] = tuple(sorted((*base[i], window)))
        result[j] = ()
    return result


def economic(inputs, base):
    # Compare skip, full and one- or two-day trims on the same initial plan.
    # Eight pseudo-months: six hits, with 0.03 expected hits per trailing day.
    result = []
    for (_, days), ((start, end),) in zip(inputs, base):
        candidates = [(0.0, ())]
        for trim in range(3):
            stop = end - trim
            hits = sum(start <= d <= stop for d in days)
            probability = (hits + 6 - 0.03 * trim) / (len(days) + 8)
            value = 2 * probability - 1 - 0.01 * (stop - start + 1)
            candidates.append((value, ((start, stop),)))
        result.append(max(candidates, key=lambda item: item[0])[1])
    return result


def features(center, days):
    # Binary features are known before the target month.
    matches = [int(d > 0 and abs(d - center) <= 3) for d in days]
    return (
        int(len(days) >= 6),
        int(0 not in days),
        int(sum(matches) * 4 >= 3 * len(days)),
        int(sum(matches[-3:]) >= 2),
        matches[-1],
        int(center <= 4),
    )


def train(state):
    # Compress identical feature vectors, keeping counts and positives.
    counts = Counter()
    for batch in state[-3:]:
        counts.update(batch)
    n = sum(counts.values())
    if n < 30:
        return None
    positives = sum(y * k for (_, y), k in counts.items())
    # Fit a depth-one tree by minimizing weighted squared error.
    splits = []
    for j in range(6):
        size = sum(x[j] * k for (x, _), k in counts.items())
        if min(size, n - size) < 10:
            continue
        yes = sum(x[j] * y * k for (x, y), k in counts.items())
        gain = yes**2 / size + (positives - yes) ** 2 / (n - size)
        splits.append(
            (gain, -j, (positives - yes + 1) / (n - size + 2), (yes + 1) / (size + 2))
        )
    split = max(splits) if splits else None
    rate = (positives + 1) / (n + 2)
    # Batch logistic regression with a regularized slope and free intercept.
    weights = [log(rate / (1 - rate))] + [0.0] * 6
    for _ in range(20):
        gradient = [0.0] + [0.02 * w for w in weights[1:]]
        for (x, y), k in sorted(counts.items()):
            vector = (1,) + x
            error = (
                (1 / (1 + exp(-sum(w * v for w, v in zip(weights, vector)))) - y)
                * k
                / n
            )
            for j, v in enumerate(vector):
                gradient[j] += v * error
        weights = [w - g for w, g in zip(weights, gradient)]

    def predict(x):
        tree = split[2 + x[-split[1]]] if split else rate
        return tree, 1 / (1 + exp(-sum(w * v for w, v in zip(weights, (1,) + x))))

    return predict


def learned(inputs, base, state):
    model = train(state)
    if model is None:
        return {"tree": base, "logistic": base}
    result = {"tree": [], "logistic": []}
    for (center, days), plan in zip(inputs, base):
        start, end = plan[0]
        for label, p in zip(("tree", "logistic"), model(features(center, days))):
            result[label].append(plan if 2 * p >= 1 + (end - start + 1) * 0.01 else ())
    return result


def strategies(inputs, base, last, state):
    return {
        "base": base,
        "absence": skip(inputs, base),
        "width": resize(inputs, base, last),
        "multiple": multiple(inputs, base, last),
        "economic": economic(inputs, base),
        **learned(inputs, base, state),
    }


def replay(folder, name, timings=None):
    totals = {}
    for seed, month, rows in load(folder, name):
        last = month_length(month)
        inputs = [(c, h) for _, c, h, _ in rows]
        outcomes = [y for _, _, _, y in rows]
        base = baseline(inputs, last)
        if seed not in totals:
            totals[seed] = {}
            state = []
        started = perf_counter_ns()
        candidates = strategies(inputs, base, last, state)
        if timings is not None:
            timings.append(perf_counter_ns() - started)
        ref = score(base, outcomes, last)
        for policy, plans in candidates.items():
            measured = score(plans, outcomes, last)
            require(
                all(measured[k] <= ref[k] for k in ("loads", "days")),
                (name, seed, month, policy),
            )
            measured["changed"] = sum(a != b for a, b in zip(plans, base))
            totals[seed].setdefault(policy, Counter()).update(measured)
        # Finalize labels only after every plan for this month is fixed.
        state.append(
            Counter(
                (features(c, h), int(y > 0 and abs(y - c) <= 3))
                for (c, h), y in zip(inputs, outcomes)
            )
        )
    return totals


def report(folder, names):
    print("dataset,seed,policy,loads,hits,days,split,changed")
    for name in names:
        for seed, policies in replay(folder, name).items():
            for policy, result in policies.items():
                print(
                    name,
                    seed,
                    policy,
                    *(result[k] for k in ("loads", "hits", "days", "split", "changed")),
                    sep=",",
                )


if __name__ == "__main__":
    report(Path(sys.argv[1]), DEVELOPMENT + ["superuser", "wiki", "titles"])
