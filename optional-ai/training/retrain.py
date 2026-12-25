"""Run once per closed period from a host scheduler. One directory per source."""

import json, pathlib, sys, tempfile, os
import numpy as np
from history import FEATURES, classic, history, sample
from train import fit
from check import fixtures


def train(parts, root):
    root = pathlib.Path(root)
    periods = sorted(parts)
    if len(periods) < 4:
        raise ValueError("Need two training periods and two closed shadow periods")
    stamp = periods[-1]
    root.mkdir(parents=True, exist_ok=True)
    out = root / str(stamp)
    if out.exists():
        raise FileExistsError(out)
    tx = np.concatenate([parts[t][0] for t in periods[:-2]])
    ty = np.concatenate([parts[t][1] for t in periods[:-2]])
    if len(np.unique(ty)) != 2:
        raise ValueError("Both outcomes required")
    with tempfile.TemporaryDirectory(dir=root) as tmp:
        stage = pathlib.Path(tmp) / "candidate"
        scores = fit(tx, ty, stage)
        fixtures(stage, scores)
        report = {
            "last_train": periods[-3],
            "closed": stamp,
            "training_rows": len(tx),
            "shadow": {},
            "mode": "SHADOW",
        }
        for t in periods[-2:]:
            x, y = parts[t]
            if len(y) < 100:
                raise ValueError("Insufficient shadow coverage")
            row = {}
            for name, fn in {"classic": classic, **scores}.items():
                p = fn(x)
                if not np.all((p >= 0) & (p <= 1)):
                    raise ValueError("Invalid prediction")
                order = np.argsort(-p, kind="stable")[: int(len(y) * 0.30)]
                row[name] = [float(np.mean((p - y) ** 2)), float(y[order].mean())]
            report["shadow"][t] = row
        candidates = [
            k
            for k in scores
            if all(
                r[k][0] < r["classic"][0] and r[k][1] > r["classic"][1]
                for r in report["shadow"].values()
            )
        ]
        report["candidate"] = min(
            candidates,
            key=lambda k: sum(r[k][0] for r in report["shadow"].values()),
            default=None,
        )
        (stage / "review.json").write_text(
            json.dumps(report, indent=2, allow_nan=False)
        )
        stage.rename(out)
    return report


def read(path):
    import csv

    data = {}
    with open(path) as f:
        rows = csv.DictReader(f)
        if rows.fieldnames != ["period", *FEATURES, "useful"]:
            raise ValueError("Unexpected schema")
        for row in rows:
            t = int(row["period"])
            x = [float(row[c]) for c in FEATURES]
            y = int(row["useful"])
            if t <= 0 or y not in (0, 1) or not np.isfinite(x).all():
                raise ValueError("Invalid training row")
            data.setdefault(t, []).append((x, y))
    return {
        t: (np.array(x, "f"), np.array(y))
        for t, values in data.items()
        for x, y in [zip(*values)]
    }


if __name__ == "__main__":
    if sys.argv[1] == "--demo":
        h = history(117, 15000)
        parts = {m + 1: sample(h, [m]) for m in range(3, 10)}
        for end in [9, 10]:
            print(train({k: v for k, v in parts.items() if k <= end}, sys.argv[2]))
    else:
        print(train(read(sys.argv[1]), sys.argv[2]))
