from history import history, sample, classic
from train import fit
from replay import replay
import pathlib, numpy as np, sys, csv


def evaluate(root, n):
    models = {
        "classic": classic,
        **fit(*sample(history(1137, 50000), range(3, 6)), root),
    }
    from check import fixtures

    fixtures(root, models)
    with open("quality.csv", "w") as f:
        w = csv.writer(f)
        w.writerow(
            [
                "month",
                "model",
                "samples",
                "brier",
                "top30",
                "cold_count",
                "cold_mean",
                "cold_actual",
            ]
        )
        for period in (6, 7, 8, 9):
            x, y = sample(history(46918, 100000), [period])
            cold = x[:, 8] == 1
            for key, fn in models.items():
                p = fn(x)
                assert np.all(np.isfinite(p)) and np.all((0 <= p) & (p <= 1))
                ix = np.argsort(-p, kind="stable")[: int(len(p) * 0.30)]
                w.writerow(
                    [
                        period + 1,
                        key,
                        len(p),
                        np.mean((p - y) ** 2),
                        y[ix].mean(),
                        cold.sum(),
                        p[cold].mean(),
                        y[cold].mean(),
                    ]
                )
    replay(n, models, "compare.csv")


if __name__ == "__main__":
    evaluate(pathlib.Path(sys.argv[1]), int(sys.argv[2]))
