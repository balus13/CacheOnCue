"""Join JMH throughput and sampled latency from the shared read fixture."""

import json
from pathlib import Path
import sys


def results(path):
    rows = json.loads(Path(path).read_text())
    samples = {}
    throughput = {}
    for row in rows:
        key = row["benchmark"].split(".")[-1], row["threads"], row["params"]["keys"]
        metric = row["primaryMetric"]
        if row["mode"] == "sample" and metric["scoreUnit"] == "ns/op":
            samples[key] = metric["scorePercentiles"]
        elif row["mode"] == "thrpt" and metric["scoreUnit"] == "ops/ns":
            allocated = row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]
            throughput[key] = metric["score"] * 1000, allocated
        else:
            raise ValueError("Unexpected JMH mode or units")
    if not throughput or samples.keys() != throughput.keys():
        raise ValueError("Incomplete JMH results")
    for key, (rate, allocated) in throughput.items():
        p = samples[key]
        yield (
            *key,
            f"{rate:.3f}",
            *(int(p[q]) for q in ("50.0", "95.0", "99.0")),
            f"{allocated:.3f}",
        )


if __name__ == "__main__":
    print("cache threads keys Mops/s p50_ns p95_ns p99_ns B/op")
    for filename in sys.argv[1:]:
        for result in results(filename):
            print(*result)
