"""Conservative replay. All rates are integer multiples of 1 / lcm(1..14)."""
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


def candidates(inputs, base, last, width):
    donors, recipients = [], []
    for i, ((center, history), (start, end)) in enumerate(zip(inputs, base)):
        n = len(history)
        require(1 <= n <= 12 and 1 <= center <= last and all(0 <= d <= 31 for d in history), "input")
        scale = UNIT // (n + 2)
        recent = history[-6:]
        if n >= 6 and all(start <= day <= end - 3 for day in recent):
            losses = sum(end-width < day <= end for day in history)
            donors.append((((losses+width)*scale, max(recent), center, history), i))
        elif end + width <= last:
            gain = sum(end < day <= end+width for day in history)
            if gain:
                recipients.append(((-gain*scale, center, history), i))
    return sorted(donors), sorted(recipients)


def proposal(inputs, base, last, width=2):
    require(width in (1, 2) and len(inputs) == len(base), "batch")
    donors, recipients = candidates(inputs, base, last, width)
    limit = min(len(donors), len(recipients))
    n = 0
    while n < limit and donors[n][0][0] + recipients[n][0][0] < 0:
        n += 1
    # Compare with the first excluded row on each side, even at the cost cutoff.
    while n and any(n < len(side) and side[n-1][0] == side[n][0] for side in (donors, recipients)):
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


def choose(inputs, base, last):
    best, margin, selected = base, 0, 0
    for width in (1, 2):
        plan, score = proposal(inputs, base, last, width)
        if score > margin:
            best, margin, selected = plan, score, width
    return best, selected
