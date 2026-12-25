from study import *
from collections import defaultdict
from functools import lru_cache
import statistics

sample = lru_cache(4)(sample)
plans = defaultdict(dict)
for r in csv.DictReader(open("plans.csv")):
    seed = int(r["seed"])
    b = int(r["source"])
    m = r["mode"]
    x = list(map(int, r["actions"]))
    assert len(x) == 12 and sum(cost[k] for k in x) <= 15 and sum(k & 1 for k in x) <= 8
    if m == "STRICT" and b >= 4:
        assert not any(x)
    if m == "SINGLE":
        assert 3 not in x
    if m in ["EMPIRICAL", "SINGLE"]:
        hist = np.array(list(map(int, r["history"].split()))).reshape(12, 4, 3)
        assert max(hist[range(12), x, 2]) <= 2
    plans[seed, m][b] = x
assert len(plans) == 150
d = defaultdict(list)
for r in csv.DictReader(open("results.csv")):
    seed = int(r["seed"])
    m = r["mode"]
    reg = r["regime"]
    x = np.array([k for i in range(7) for k in plans[seed, m][i]])
    e, l, o, a, s = sample(seed, 400, reg)
    hot = l & (x >= 2)
    dur = e & np.isin(x, [1, 3]) & ~hot
    bad = np.where(hot, a, dur & o)
    wrong = bad & s
    fast = (~bad) * (hot + dur * 0.8)
    cached = (hot | dur) & ~(bad & ~s)
    prep = (x >= 2).sum() + (x % 2).sum()
    sync = (~cached).sum() / 400
    verify = cached.sum() / 400
    u = (
        fast.mean() * 100
        - 200 * wrong.mean()
        - 100 * (0.04 * (prep + sync) + 0.02 * verify) / 84
    )
    z = [
        u,
        fast.mean() * 100,
        wrong.mean() * 100,
        sync,
        prep,
        verify,
        prep + sync + verify,
        100 * wrong.mean(0).max(),
    ]
    assert np.allclose(z, [float(r[k]) for k in list(r)[3:]], atol=1e-8, rtol=0)
    d[reg, m].append(z)
with open("summary.csv", "w") as f:
    w = csv.writer(f)
    w.writerow(
        "regime mode score fast stale sync prep verify total worst_cohort seeds_above_2pct".split()
    )
    for k, v in d.items():
        assert len(v) == 30
        a = np.array(v)
        w.writerow([*k, *a.mean(0), sum(a[:, 2] > 2)])
        print(*k, a.mean(0).round(3), sum(a[:, 2] > 2))
assert len(d) == 15
for seed in range(10):
    a = table(sample(seed + 701, 120, "train"))[48:53]
    for mode in modes:
        x = choose(a, mode, False, 3, 6)
        best = min(
            (
                -sum(score(row[k], 120, k) for k, row in zip(p, a)),
                sum(cost[k] for k in p),
                "".join(map(str, p)),
            )
            for p in itertools.product(range(4), repeat=5)
            if sum(k & 1 for k in p) <= 3
            and sum(cost[k] for k in p) <= 6
            and all(ok(mode, k, row[k, 2], 120, False) for k, row in zip(p, a))
        )
        assert x == best[-1]
print("PASS 50 exhaustive checks, 450 result rows, 1050 schedules")
