"""Time replay-only alternatives, excluding file reads and SDK forecasting."""

from pathlib import Path
from statistics import median
from time import perf_counter_ns
import sys

from forecast_audit import DEVELOPMENT, ensemble, load, month_length, require, segment


def main(folder):
    rows = [
        (o, c, h, month_length(m))
        for dataset in DEVELOPMENT
        for seed, m, group in load(folder, dataset)
        if seed == 212
        for o, c, h, _ in group
    ]
    require(len(rows) == 9510, "development budget")
    results = {"segment": [], "vote": []}
    for round_id in range(12):
        for mode in ("segment", "vote") if round_id % 2 == 0 else ("vote", "segment"):
            start = perf_counter_ns()
            if mode == "segment":
                checksum = sum(segment(c, h) == "regular" for _, c, h, _ in rows)
            else:
                checksum = sum(ensemble(o, c, h, last) != c for o, c, h, last in rows)
            elapsed = perf_counter_ns() - start
            require(checksum == (7668 if mode == "segment" else 258), mode)
            if round_id >= 2:
                results[mode].append(elapsed / len(rows))
    for mode, samples in results.items():
        print(mode, "ns per row, median of ten batches", round(median(samples)))


if __name__ == "__main__":
    main(Path(sys.argv[1]))
