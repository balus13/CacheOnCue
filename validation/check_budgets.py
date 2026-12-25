"""Verify budget arithmetic and the locked RC56 comparison separately from replay."""

from collections import Counter, defaultdict

from forecast_audit import DEVELOPMENT, REFERENCE, require, tables

POLICIES = ("base", "absence", "width", "multiple", "economic", "tree", "logistic")
SETS = DEVELOPMENT + ["wiki", "superuser", "titles"]


def check(rows):
    keys = {
        (name, seed, policy)
        for name in SETS
        for seed in range(212, 232)
        for policy in POLICIES
    }
    scores = {}
    totals = defaultdict(Counter)
    references = defaultdict(Counter)
    for (name, seed, _), (n, h) in REFERENCE.items():
        references[name, seed].update(loads=n, hits=h)
    for row in tables("external-adaptive.csv"):
        if row["dataset"] == "wiki":
            references["wiki", int(row["seed"])].update(
                {
                    k: sum(
                        int(row[g + "_" + k])
                        for g in ("limited", "regular", "variable")
                    )
                    for k in ("loads", "hits")
                }
            )
    months = {(s, f"2016-{m:02}") for s in range(212, 232) for m in range(7, 13)}
    for row in tables("title-reference.csv"):
        key = int(row["seed"]), row["month"]
        require(key in months and 0 <= int(row["hits"]) <= int(row["loads"]), key)
        months.remove(key)
        references["titles", int(row["seed"])].update(
            loads=int(row["loads"]), hits=int(row["hits"])
        )
    require(not months, "missing title months")
    for row in rows:
        name, seed, policy = row["dataset"], int(row["seed"]), row["policy"]
        key = name, seed, policy
        require(key in keys, key)
        keys.remove(key)
        loads, hits, days, split, changed = (
            int(row[k]) for k in ("loads", "hits", "days", "split", "changed")
        )
        require(
            0 <= hits <= loads - split
            and 0 <= 2 * split <= loads
            and loads <= days <= 9 * loads,
            key,
        )
        require(policy == "multiple" or split == 0, key)
        scores[key] = loads, hits, days, split, changed
        group = "development" if name in DEVELOPMENT else name
        totals[group, seed, policy].update(loads=loads, hits=hits, days=days)
    require(not keys, "incomplete results")
    for (name, seed, policy), (n, h, d, s, count) in scores.items():
        loads, hits, days, _, _ = scores[name, seed, "base"]
        reference = references[name, seed]
        require((loads, hits) == (reference["loads"], reference["hits"]), name)
        require(
            n <= loads and d <= days and abs(h - hits) <= count <= loads, (name, policy)
        )
        if policy == "base":
            require(count == 0 and 4 * loads <= days <= 7 * loads, name)
        if policy == "width":
            require((n, d) == (loads, days) and count % 2 == 0, name)
        if policy == "multiple":
            require(n == loads and count == 2 * s and s <= days - d <= 4 * s, name)
        if policy in ("absence", "tree", "logistic"):
            require(
                count == loads - n
                and 0 <= hits - h <= count
                and 4 * count <= days - d <= 7 * count,
                name,
            )
    return totals


def effects(totals, group, seed, policy):
    base, trial = (totals[group, seed, p] for p in ("base", policy))
    hits, loads, days = (trial[k] - base[k] for k in ("hits", "loads", "days"))
    return hits, loads - hits, days, 200 * hits - 100 * loads - days


def main():
    totals = check(tables("budgets.csv"))
    expected = {
        "development": (9510, 7200, 66344, 1, 13),
        "wiki": (7614, 6045, 46023, 14, 38),
        "superuser": (575, 463, 4020, -1, 3),
        "titles": (1622, 1384, 11322, -2, 4),
    }
    eligible = set(POLICIES[1:])
    for group, target in expected.items():
        base = totals[group, 212, "base"]
        for policy in POLICIES[1:]:
            changes = [effects(totals, group, seed, policy) for seed in range(212, 232)]
            hits = [x[0] for x in changes]
            if policy == "width":
                require(
                    (base["loads"], base["hits"], base["days"], min(hits), max(hits))
                    == target,
                    group,
                )
            strict = group in ("development", "titles")
            if any(
                h < 0 or calls > 0 or days > 0 or u < int(strict)
                for h, calls, days, u in changes
            ):
                eligible.discard(policy)
            print(
                group, policy, "seed 212", changes[0], "hit range", min(hits), max(hits)
            )
    require(not eligible, "review promotion decision")
    print("PASS 2800 paired policy records, keep RC50")


if __name__ == "__main__":
    main()
