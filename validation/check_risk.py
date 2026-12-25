"""Cross-check RC80 arithmetic, paired reference, coverage and decision."""

from collections import Counter, defaultdict

from forecast_audit import require, tables
from risk_replay import ALL, FIELDS, FRESH, POLICIES


def check(totals, months):
    years = {"houston": 2011, "flights": 2013, "nyc23": 2023}
    seeds = range(212, 232)
    keys = {(p, s, label) for p in ALL + FRESH for s in seeds for label in POLICIES}
    periods = {
        (p, s, label, f"{year}-{m:02}")
        for p, year in years.items()
        for s in seeds
        for label in POLICIES
        for m in range(7, 13)
    }
    ref = {
        (r["panel"], int(r["seed"])): tuple(
            int(r[k])
            for k in ("loads", "hits", "days", "moves", "capped_wins", "capped_losses")
        )
        for r in tables("peak-totals.csv")
    }
    require(len(keys) == 2400 and len(periods) == 1440 and len(ref) == 560, "coverage")
    sums = defaultdict(Counter)
    baseline = {}
    deltas = Counter()
    for records, expected, size in [(months, periods, 1), (totals, keys, 6)]:
        for r in records:
            panel, seed, policy = r["panel"], int(r["seed"]), r["policy"]
            group = panel, seed, policy
            key = (*group, r["month"]) if size == 1 else group
            require(key in expected, key)
            expected.remove(key)
            data = tuple(int(r[k]) for k in FIELDS)
            n, h, days, moved, wins, losses, zero, one, two = data
            require(min(data) >= 0 and h <= n and 4 * n <= days <= 7 * n, key)
            require(
                moved <= n and moved % 2 == 0 and max(wins, losses) <= moved // 2, key
            )
            require(wins <= n - h and losses <= h and zero + one + two == size, key)
            require((zero == size) == (moved == 0) and moved >= 2 * (one + two), key)
            require(not one or policy in ("adaptive", "guarded"), key)
            same = panel, seed, r.get("month")
            require(baseline.setdefault(same, data[:3]) == data[:3], key)
            if size == 1:
                sums[group].update(dict(zip(FIELDS, data)))
                continue
            if panel in years:
                require(tuple(sums[group][k] for k in FIELDS) == data, key)
            if panel in ALL and policy == "paired":
                require(data[:6] == ref[panel, seed], key)
            category = panel if panel in years else "prior"
            deltas[category, policy, seed] += wins - losses
        require(not expected, "missing rows")
    for policy in POLICIES:
        passed = all(
            deltas[p, policy, seed] >= int(p in FRESH)
            for p in [*years, "prior"]
            for seed in seeds
        )
        require(not passed, "review updated adoption evidence")
    for seed in seeds:
        for p in FRESH:
            require(
                deltas[p, "paired", seed] > 0 and deltas[p, "guarded", seed] == 0, p
            )
        require(
            deltas["flights", "paired", seed] < 0
            and deltas["flights", "guarded", seed] == 0,
            seed,
        )


if __name__ == "__main__":
    check(tables("risk-totals.csv"), tables("risk-months.csv"))
    print(
        "PASS 2400 totals and 1440 monthly comparisons. No policy qualifies for adoption."
    )
