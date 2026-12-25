"""Compare post-collection drift within each runtime, never across runtimes."""

import statistics
import sys
from collections import defaultdict

samples = defaultdict(list)
for line in sys.stdin:
    if not line.startswith("HEAP "):
        continue
    _, sdk, batch, size = line.split()
    if int(batch) != len(samples[sdk]) or int(size) <= 0:
        raise ValueError(line)
    samples[sdk].append(int(size))
if set(samples) != {"Go", "Kotlin", "Java", "CSharp", "TypeScript", "Python"}:
    raise ValueError("Incomplete SDK set")
failed = []
for sdk, values in sorted(samples.items()):
    if len(values) != 6:
        raise ValueError(sdk)
    drift = statistics.median(values[-2:]) - statistics.median(values[1:3])
    print(sdk, *values, "drift", drift)
    if drift > 8 * 1024 * 1024:
        failed.append(sdk)
if failed:
    sys.exit("Investigate growth: " + ", ".join(failed))
