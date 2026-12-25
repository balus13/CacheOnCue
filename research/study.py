from p5 import sample, N
import numpy as np, csv, itertools, math

modes = ["OPEN", "EMPIRICAL", "WILSON", "STRICT", "SINGLE"]
cost = [0, 1, 1, 2]


def table(data):
    e, l, old, new, silent = data
    rows = []
    for k in range(4):
        hot = l & bool(k & 2)
        dur = e & ~hot & bool(k & 1)
        stale = ((hot & new) | (dur & old)) & silent
        rows.append(
            np.stack([(hot & ~new).sum(0), (dur & ~old).sum(0), stale.sum(0)], axis=1)
        )
    return np.stack(rows, axis=1)


def score(t, n, k):
    h, d, w = map(int, t)
    cached = h + d + w
    return 100 * h + 80 * d - 200 * w - 4 * (cost[k] * n + n - cached) - 2 * cached


def ok(mode, k, w, n, trusted):
    if k == 0:
        return True
    if mode == "SINGLE" and k == 3:
        return False
    if mode == "OPEN":
        return True
    if trusted:
        return w == 0
    if mode == "STRICT":
        return False
    if mode == "WILSON":
        p = w / n
        z = 1.96
        return (
            p + z * z / (2 * n) + z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
        ) / (1 + z * z / n) <= 0.04
    return 50 * w <= n


def choose(a, mode, t, early=8, cap=15):
    v = {(0, 0): (0, "")}
    for row in a:
        nxt = {}
        for k in range(4):
            if not ok(mode, k, int(row[k, 2]), 120, t):
                continue
            s = score(row[k], 120, k)
            for (e, c), (loss, x) in v.items():
                key = e + (k & 1), c + cost[k]
                if key[0] <= early and key[1] <= cap:
                    nxt[key] = min(nxt.get(key, (10**12, "")), (loss - s, x + str(k)))
        v = nxt
    return min((loss, c, x) for (e, c), (loss, x) in v.items())[2]


def main():
    with open("plans.csv", "w") as g, open("results.csv", "w") as f:
        w = csv.writer(f)
        w.writerow(
            "seed regime mode score fast stale sync prep verify total worst_cohort".split()
        )
        g.write("seed,source,mode,actions,history\n")
        for seed in range(601, 631):
            a = table(sample(seed, 120, "train"))
            plans = {}
            for m in modes:
                x = ""
                for b in range(7):
                    part = a[12 * b : 12 * b + 12]
                    p = choose(part, m, b < 4)
                    x += p
                    g.write(
                        f"{seed},{b},{m},{p},"
                        + " ".join(map(str, part.flatten()))
                        + "\n"
                    )
                plans[m] = np.array(list(map(int, x)))
            for regime in ["stable", "outage", "drift"]:
                a = table(sample(seed, 400, regime))
                for m, x in plans.items():
                    z = a[np.arange(N), x]
                    h, d, wrong = z.sum(0) / 400
                    cached = h + d + wrong
                    prep = sum(cost[k] for k in x)
                    sync = N - cached
                    fast = h + 0.8 * d
                    utility = fast - 2 * wrong - 0.04 * (prep + sync) - 0.02 * cached
                    assert (
                        abs(
                            utility
                            - sum(score(r, 400, k) for r, k in zip(z, x)) / 40000
                        )
                        < 1e-7
                    )
                    w.writerow(
                        [
                            seed,
                            regime,
                            m,
                            utility * 100 / N,
                            fast * 100 / N,
                            wrong * 100 / N,
                            sync,
                            prep,
                            cached,
                            prep + sync + cached,
                            max(z[:, 2]) / 4,
                        ]
                    )


if __name__ == "__main__":
    main()
