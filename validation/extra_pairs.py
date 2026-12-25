"""Evaluate disjoint sender groups and write JVM reference vectors separately."""

from pathlib import Path
import sys

from pair_vectors import emit
from transfer import load, month_length, require


def replay(folder, output):
    print("panel,seed,month,loads,hits,exposure,moved,days,wins,losses", file=output)
    for i in range(1, 5):
        name = f"stack{i}"
        for seed, month, cases in load(folder, name, extra=True):
            last = month_length(month)
            require(
                all(
                    1 <= c <= last
                    and 0 <= y <= last
                    and 1 <= len(h) <= 12
                    and all(0 <= d <= 31 for d in h)
                    for _, c, h, y in cases
                ),
                name,
            )
            hits = sum(y > 0 and abs(y - c) <= 3 for _, c, _, y in cases)
            days = sum(min(last, c + 3) - max(1, c - 3) + 1 for _, c, _, _ in cases)
            print(
                name,
                seed,
                month,
                len(cases),
                hits,
                days,
                *emit(month, cases),
                sep=",",
                file=output,
            )


if __name__ == "__main__":
    with open(sys.argv[2], "w") as target:
        replay(Path(sys.argv[1]), target)
