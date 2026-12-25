"""Conservative replay. All rates are integer multiples of 1 / lcm(1..14)."""

from collections import Counter

from transfer import require

UNIT = 360360


def peak(plan):
    changes = [0] * 33
    for start, end in plan:
        changes[start] += 1
        changes[end + 1] -= 1
    high = active = 0
    for change in changes:
        active += change
        high = max(high, active)
    return high


def candidates(inputs, base, last, width, guarded=False):
    donors, recipients = [], []
    for i, ((center, history), (start, end)) in enumerate(zip(inputs, base)):
        n = len(history)
        require(
            1 <= n <= 12 and 1 <= center <= last and all(0 <= d <= 31 for d in history),
            "input",
        )
        scale = UNIT // (n + 2)
        recent = history[-6:]
        if guarded and (n < 6 or 0 in recent):
            continue
        if n >= 6 and all(start <= day <= end - 3 for day in recent):
            losses = sum(end - width < day <= end for day in history)
            donors.append((((losses + width) * scale, max(recent), center, history), i))
        elif end + width <= last:
            gain = sum(end < day <= end + width for day in history)
            if gain >= (2 if guarded else 1):
                recipients.append(((-gain * scale, center, history), i))
    return sorted(donors), sorted(recipients)


def proposal(inputs, base, last, width=2, guarded=False):
    require(width in (1, 2) and len(inputs) == len(base), "batch")
    donors, recipients = candidates(inputs, base, last, width, guarded)
    limit = min(len(donors), len(recipients))
    n = 0
    while n < limit and donors[n][0][0] + recipients[n][0][0] < 0:
        n += 1
    # Compare with the first excluded row on each side, even at the cost cutoff.
    while n and any(
        n < len(side) and side[n - 1][0] == side[n][0] for side in (donors, recipients)
    ):
        n -= 1
    if not n:
        return base, 0
    result = base.copy()
    margin = 0
    for side, shift in ((donors, -width), (recipients, width)):
        for rank, index in side[:n]:
            start, end = result[index]
            result[index] = start, end + shift
            margin -= rank[0]
    if peak(result) > peak(base):
        return base, 0
    return result, margin


def weak_support(inputs, base, last):
    counts = Counter(c for c, _ in inputs)
    majority = next((c for c, n in counts.items() if n > len(inputs) // 2), None)
    if majority is None:
        return False
    _, recipients = candidates(inputs, base, last, 2)
    evidence = [
        sum(majority + 4 <= d <= majority + 5 for d in inputs[i][1])
        for _, i in recipients
        if inputs[i][0] == majority
    ]
    return not evidence or evidence.count(1) * 2 > len(evidence)


def choose(inputs, base, last, guarded=False):
    if guarded and weak_support(inputs, base, last):
        return base, 0
    best, margin, selected = base, 0, 0
    for width in (1, 2):
        plan, score = proposal(inputs, base, last, width, guarded)
        if score > margin:
            best, margin, selected = plan, score, width
    return best, selected
