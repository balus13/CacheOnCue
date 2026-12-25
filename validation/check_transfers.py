"""Cross-check frozen transfers against prior baselines and monthly feedback."""

from collections import Counter, defaultdict

from forecast_audit import DEVELOPMENT, REFERENCE, require, tables

FIELDS = "moved days wins losses".split()
POLICIES = "rc52 stable adaptive guarded".split()


def values(row):
    moved, days, wins, losses = (int(row[k]) for k in FIELDS)
    require(moved % 2 == 0 and moved // 2 <= days <= moved, "paired transfers")
    require(0 <= wins <= moved // 2 and 0 <= losses <= moved // 2, "paired outcomes")
    return Counter(dict(zip(FIELDS, (moved, days, wins, losses))))


def check(rows, trace):
    months = defaultdict(set)
    for name, seed, month in REFERENCE:
        months[name, seed].add(month)
    base = {}
    width = {}
    for r in tables("budgets.csv"):
        key = r["dataset"], int(r["seed"])
        if r["policy"] == "base":
            base[key] = tuple(int(r[k]) for k in ("loads", "hits", "days"))
        if r["policy"] == "width":
            width[key] = int(r["hits"]), int(r["changed"])
    stack = defaultdict(Counter)
    for r in tables("stack-reference.csv"):
        key = "stack", int(r["seed"])
        stack[key].update(loads=int(r["loads"]), hits=int(r["hits"]))
    for seed in range(212, 232):
        for name, first in [
            ("wiki", "2007-07"),
            ("titles", "2016-07"),
            ("stack", "2015-09"),
        ]:
            year, month = map(int, first.split("-"))
            months[name, seed] = {
                f"{year + i // 12}-{i % 12 + 1:02}" for i in range(month - 1, month + 5)
            }
    expected = {(k, p) for k in months for p in POLICIES}
    require(len(expected) == 1680 and len(stack) == 20, "panel count")
    sums = defaultdict(Counter)
    prior = defaultdict(list)
    for row in trace:
        key = row["dataset"], int(row["seed"])
        month = row["month"]
        require(months[key] and month == min(months[key]), key)
        months[key].remove(month)
        past = prior[key][-3:]
        on = bool(past and past[-1] >= 0 and sum(past) > 0)
        require(int(row["enabled"]) == on, (key, month))
        data = values(row)
        prior[key].append(data["wins"] - data["losses"])
        sums[key, "adaptive"].update(data)
        if on:
            sums[key, "guarded"].update(data)
    require(all(len(prior[k]) == 6 and not months[k] for k in months), "missing months")
    net = Counter()
    for row in rows:
        key = name, seed = row["dataset"], int(row["seed"])
        policy = row["policy"]
        require((key, policy) in expected, key)
        expected.remove((key, policy))
        n, hits, exposure, flips = (
            int(row[k]) for k in ("loads", "hits", "exposure", "reversed_changes")
        )
        if name == "stack":
            require((n, hits) == (stack[key]["loads"], stack[key]["hits"]), key)
        require(base.setdefault(key, (n, hits, exposure)) == (n, hits, exposure), key)
        require(0 <= flips <= n and n <= exposure <= 7 * n, key)
        data = values(row)
        require(
            data["moved"] <= n and data["wins"] <= n - hits and data["losses"] <= hits,
            key,
        )
        delta = data["wins"] - data["losses"]
        if policy in ("adaptive", "guarded"):
            require(data == sums[key, policy], key)
        else:
            require(data["days"] == data["moved"], key)
        if policy == "rc52" and name != "stack":
            require((hits + delta, data["moved"]) == width[key], key)
        net["dev" if name in DEVELOPMENT else name, seed, policy] += delta
    require(not expected, "missing results")
    for (group, seed, policy), delta in net.items():
        if policy in ("stable", "adaptive"):
            require(delta >= int(group in ("dev", "stack")), (group, seed, policy))


if __name__ == "__main__":
    check(tables("transfers.csv"), tables("guard.csv"))
    print("PASS 1680 transfer totals and 2520 shadow months")
