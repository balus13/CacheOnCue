"""Report absence calibration and offline planning cost on fixed input logs."""

from pathlib import Path
from statistics import median
import sys
from time import perf_counter_ns

from budget_replay import DEVELOPMENT, absence, load, replay


def measure(folder, names, repeat):
    count = missing = 0
    predicted = error = 0.0
    for name in names:
        for seed, _, rows in load(folder, name):
            if seed != 212:
                continue
            for _, _, days, actual in rows:
                p = absence(days)
                count += 1
                missing += actual == 0
                predicted += p
                error += (p - (actual == 0)) ** 2
    print(
        names[0],
        "n",
        count,
        "absent",
        missing,
        "mean predicted",
        round(predicted / count, 5),
        "Brier",
        round(error / count, 6),
        "always present",
        round(missing / count, 6),
    )
    if repeat:
        samples = []
        for _ in range(4):
            timings = []
            start = perf_counter_ns()
            n = sum(
                v["base"]["loads"]
                for name in names
                for v in replay(folder, name, timings).values()
            )
            samples.append((sum(timings) / n, (perf_counter_ns() - start) / n))
        print(
            "median ns/row over three runs after warmup, alternatives and full replay",
            *(round(median(x)) for x in zip(*samples[1:])),
        )


if __name__ == "__main__":
    for group in (DEVELOPMENT, ["superuser"], ["wiki"], ["titles"]):
        measure(Path(sys.argv[1]), group, "--timing" in sys.argv[2:])
