"""Compare matched SDK runs. Exit nonzero for incomplete data or material regressions."""

import argparse
import csv
import math
from statistics import median


def read(path):
    groups = {}
    with open(path, newline="") as stream:
        for row in csv.DictReader(stream):
            key = row["sdk"], int(row["workers"])
            samples = groups.setdefault(key, {})
            trial = int(row["trial"])
            calls, ns, p50, p95, p99 = (
                int(row[k]) for k in ("calls", "ns", "p50_ns", "p95_ns", "p99_ns")
            )
            speed = float(row["ops_s"])
            if (
                trial in samples
                or trial < 1
                or key[1] <= 0
                or calls != 50 * key[1]
                or not 0 <= p50 <= p95 <= p99 <= ns
                or p99 == 0
                or not math.isclose(speed, key[1] * 500e9 / ns, rel_tol=1e-6)
            ):
                raise ValueError(f"Invalid measurement {key} trial {trial}")
            samples[trial] = speed, p99
    expected = {"Go", "Java", "Kotlin", "TypeScript", "Python", "CSharp"}
    levels = {n for _, n in groups}
    if levels not in ({1, 8, 32, 64}, {128, 256, 512, 1024}) or set(groups) != {
        (s, n) for s in expected for n in levels
    }:
        raise ValueError("Incomplete SDK matrix")
    for key, samples in groups.items():
        if len(samples) < 3 or set(samples) != set(range(1, len(samples) + 1)):
            raise ValueError(f"Require at least three consecutive trials for {key}")
    return groups


def compare(base, current):
    if base.keys() != current.keys():
        raise ValueError("Different workloads")
    failures = []
    for key in sorted(base):
        ratios = [
            median(x[i] for x in current[key].values())
            / median(x[i] for x in base[key].values())
            for i in (0, 1)
        ]
        if ratios[0] < 0.8 or ratios[1] > 1.3:
            failures.append(key)
        print(*key, "throughput", round(ratios[0], 3), "p99", round(ratios[1], 3))
    return failures


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("baseline")
    parser.add_argument("candidate")
    args = parser.parse_args()
    failed = compare(read(args.baseline), read(args.candidate))
    if failed:
        raise SystemExit(f"Repeat on an isolated host: {failed}")
