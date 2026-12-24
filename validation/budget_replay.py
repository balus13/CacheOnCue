"""Budgeted alternatives for the RC50 diagnostic logs. No changes to the SDK."""
from collections import Counter
from pathlib import Path
import sys

from forecast_audit import DEVELOPMENT, load, month_length, require


def absence(days):
    """Beta(1,1) posterior mean for months without an observed event."""
    return (days.count(0) + 1) / (len(days) + 2)


def baseline(inputs, last):
    return [((max(1, c - 3), min(last, c + 3)),) for c, _ in inputs]


def skip(inputs, base):
    return [() if absence(days) >= 0.5 else plan for (_, days), plan in zip(inputs, base)]


def score(plans, outcomes, last):
    require(len(plans) == len(outcomes), "missing prediction")
    counts = Counter()
    for plan, y in zip(plans, outcomes):
        previous = -1
        require(0 <= y <= last, "invalid outcome")
        for start, end in plan:
            require(1 <= start <= end <= last and start > previous + 1, "overlapping or invalid windows")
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


def strategies(inputs, base, last, state):
    return {"base": base, "absence": skip(inputs, base), "width": resize(inputs, base, last)}


def replay(folder, name):
    totals = {}
    for seed, month, rows in load(folder, name):
        last = month_length(month)
        inputs = [(c, h) for _, c, h, _ in rows]
        outcomes = [y for _, _, _, y in rows]
        base = baseline(inputs, last)
        if seed not in totals:
            totals[seed] = {}
            state = []
        candidates = strategies(inputs, base, last, state)
        ref = score(base, outcomes, last)
        for policy, plans in candidates.items():
            measured = score(plans, outcomes, last)
            require(all(measured[k] <= ref[k] for k in ("loads", "days")), (name, seed, month, policy))
            totals[seed].setdefault(policy, Counter()).update(measured)
    return totals


def report(folder, names):
    print("dataset,seed,policy,loads,hits,days,split")
    for name in names:
        for seed, policies in replay(folder, name).items():
            for policy, result in policies.items():
                print(name, seed, policy, *(result[k] for k in ("loads", "hits", "days", "split")), sep=",")


if __name__ == "__main__":
    report(Path(sys.argv[1]), DEVELOPMENT)
