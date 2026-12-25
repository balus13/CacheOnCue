"""Stream local reference vectors to VerifyPairs without exporting outcomes."""

from pathlib import Path
import sys

from transfer import PANELS, audit, baseline, load, month_length, stable


def emit(month, cases):
    inputs = [(c, h) for _, c, h, _ in cases]
    last = month_length(month)
    base = [p[0] for p in baseline(inputs, last)]
    plan = stable(inputs, base, last)
    metrics = audit(base, plan, [y for _, _, _, y in cases], last)
    print(month, len(inputs))
    for (c, h), (a, b) in zip(inputs, plan):
        print(c, ",".join(map(str, h)), a, b)
    return metrics


if __name__ == "__main__":
    for name in PANELS:
        for _, month, cases in load(Path(sys.argv[1]), name):
            emit(month, cases)
