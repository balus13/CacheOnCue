import numpy as np, itertools, csv

N = 84


def sample(seed, n, reg):
    rng = np.random.default_rng([seed, 0 if reg == "train" else 1])
    U = rng.random((n, 7, 4))
    V = rng.random((n, N, 2))
    b = np.arange(N) // 12
    silent = b >= 4
    early = U[:, b, 0] >= 0.05
    late = U[:, b, 1] >= np.minimum(
        0.95,
        np.array([0.02, 0.08, 0.22, 0.5, 0.08, 0.32, 0.65])[b]
        + (0.28 if reg == "outage" else 0),
    )
    h = np.tile(
        [0.001, 0.004, 0.01, 0.02, 0.04, 0.08, 0.12, 0.18, 0.25, 0.36, 0.52, 0.75], 7
    )
    if reg == "drift":
        h = np.where(silent, np.minimum(0.95, h + 0.35), h)
    before = V[:, :, 0] < h
    after = V[:, :, 1] < h * 0.35
    return early, late, before | after, after, silent


def scores(data, guard):
    e, l, old, new, silent = data
    # event means by group and action: expected fast-correct, wrong, synchronous
    a = np.zeros((N, 4, 3))
    for k in range(4):
        hot = l & bool(k & 2)
        dur = e & ~hot & bool(k & 1)
        if k == 3:
            dur &= ~guard
        stale = (hot & new) | (dur & old)
        a[:, k, 0] = ((hot & ~new) + 0.8 * (dur & ~old)).mean(0)
        a[:, k, 1] = (stale & silent).mean(0)
        a[:, k, 2] = ((~(hot | dur)) | (stale & ~silent)).mean(0)
    return a


cost = np.array([0, 1, 1, 2])


def net(a, price):
    return a[:, :, 0] - 2 * a[:, :, 1] - price * cost


def plan(v, cap, menu, strict=False, width=12, earlylim=8):
    # retain best partial assignment per early/late pair, then per total
    total = {0: (0, ())}
    for start in range(0, len(v), width):
        local = {(0, 0): (0, ())}
        for row in v[start : start + width]:
            nxt = {}
            for (e, l), (s, p) in local.items():
                for k in menu:
                    key = (e + (k & 1), l + (k >> 1))
                    if key[0] > earlylim or key[1] > width:
                        continue
                    z = s + row[k]
                    if key not in nxt or z > nxt[key][0] + 1e-12:
                        nxt[key] = (z, p + (k,))
            local = nxt
        cand = {}
        for (e, l), (z, p) in local.items():
            if e + l not in cand or z > cand[e + l][0] + 1e-12:
                cand[e + l] = (z, p)
        mix = {}
        for c, (s, x) in total.items():
            for j, (z, p) in cand.items():
                if c + j <= cap and (c + j not in mix or s + z > mix[c + j][0] + 1e-12):
                    mix[c + j] = (s + z, x + p)
        total = mix
    best = cap if strict else max(total, key=lambda c: (round(total[c][0], 11), -c))
    x = np.array(total[best][1])
    assert cost[x].sum() == best <= cap
    assert max((x.reshape(-1, width) & 1).sum(1)) <= earlylim
    return x


def check():
    for seed in range(10):
        v = np.random.default_rng(seed).normal(size=(6, 4))
        for strict in (True, False):
            x = plan(v, 6, range(4), strict, 3, 2)
            opt = max(
                sum(v[i, k] for i, k in enumerate(p))
                for p in itertools.product(range(4), repeat=6)
                if sum(cost[list(p)]) <= 6
                and (not strict or sum(cost[list(p)]) == 6)
                and all(sum(k & 1 for k in p[i : i + 3]) <= 2 for i in [0, 3])
            )
            assert abs(opt - v[range(6), x].sum()) < 1e-8
    print("20 exhaustive checks passed")


def main():
    check()
    with open("results.csv", "w") as f:
        w = csv.writer(f)
        w.writerow(
            "seed cap price regime policy utility fast stale sync calls both actions".split()
        )
        for seed in range(501, 531):
            tr = sample(seed, 120, "train")
            e, l, old, new, silent = tr
            obs = (e & ~l).sum(0)
            block = silent & (
                (obs < 10) | (((e & ~l & old).sum(0) / np.maximum(1, obs)) > 0.05)
            )
            a = scores(tr, np.zeros(N, bool))
            g = scores(tr, block)
            plans = {}
            for cap, price in [(84, 0.04), (105, 0.04), (105, 0), (105, 0.15)]:
                v = net(a, price)
                s = plan(v, cap, range(3))
                m = plan(v, cap, range(4))
                equal = plan(v, int(cost[s].sum()), range(4), True)
                assert (
                    v[range(N), m].sum() + 1e-8
                    >= v[range(N), equal].sum()
                    >= v[range(N), s].sum() - 1e-8
                )
                plans[cap, price] = dict(
                    single=s,
                    mixed=m,
                    equal=equal,
                    guard=plan(net(g, price), cap, range(4)),
                    late=np.full(N, 2),
                )
            for reg in ["stable", "outage", "drift"]:
                data = sample(seed, 400, reg)
                raw = scores(data, np.zeros(N, bool))
                guarded = scores(data, block)
                for (cap, price), methods in plans.items():
                    for name, x in methods.items():
                        a = guarded if name == "guard" else raw
                        fast, stale, sync = a[np.arange(N), x].mean(0) * 100
                        calls = int(cost[x].sum())
                        u = fast - 2 * stale - 100 * price * calls / N
                        w.writerow(
                            [
                                seed,
                                cap,
                                price,
                                reg,
                                name,
                                u,
                                fast,
                                stale,
                                sync,
                                calls,
                                int(sum(x == 3)),
                                "".join(map(str, x)),
                            ]
                        )
    print("done")


if __name__ == "__main__":
    main()
