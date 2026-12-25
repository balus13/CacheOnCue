"""Linux replay microbenchmark. Timings exclude data generation and tracing."""

import random
import resource
from statistics import median
import sys
from time import perf_counter_ns
import tracemalloc

from transfer import adaptive, audit, stable


def measure(plan, n):
    rng = random.Random(212)
    inputs = [
        (
            10,
            tuple(rng.randint(1, 10) for _ in range(6))
            if i % 2
            else tuple(rng.randint(11, 15) for _ in range(6)),
        )
        for i in range(n)
    ]
    base = [(7, 13)] * n
    expected = plan(inputs, base, 30)
    audit(base, expected, [10] * n, 30)
    times = []
    for _ in range(40):
        start = perf_counter_ns()
        result = plan(inputs, base, 30)
        times.append((perf_counter_ns() - start) / 1e6)
        if result != expected:
            raise ValueError("unstable plan")
    tracemalloc.start()
    plan(inputs, base, 30)
    peak = tracemalloc.get_traced_memory()[1]
    tracemalloc.stop()
    print(
        plan.__name__,
        n,
        round(median(times), 3),
        round(sorted(times)[37], 3),
        peak,
        resource.getrusage(resource.RUSAGE_SELF).ru_maxrss,
    )


if __name__ == "__main__":
    measure({"adaptive": adaptive, "stable": stable}[sys.argv[1]], int(sys.argv[2]))
