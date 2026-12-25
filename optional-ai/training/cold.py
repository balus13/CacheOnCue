from history import history
import numpy as np, csv


def counts(seed, n):
    b, auto, first, dates = history(seed, n)
    return [(b[first == m], dates[m, first == m]) for m in range(3, 10)]


a = counts(32890, 1000000)
t = counts(12820, 1000000)
with open("cold.csv", "w") as f:
    w = csv.writer(f)
    w.writerow(
        ["source", "n", "best_start", "train", "check_n", "observed", "admitted"]
    )
    for j in range(7):
        y = np.concatenate([d[b == j] for b, d in a[:4]])
        z = np.concatenate([d[b == j] for b, d in t[4:]])
        scores = [np.mean((y >= i) & (y < i + 4)) for i in range(1, 26)]
        i = np.argmax(scores) + 1
        w.writerow(
            [
                j + 1,
                len(y),
                i,
                max(scores),
                len(z),
                np.mean((z >= i) & (z < i + 4)),
                int(max(scores) > 0.15 and j >= 2),
            ]
        )
