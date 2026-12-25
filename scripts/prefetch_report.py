"""Check paired synthetic trials and print a pooled, visit-weighted comparison."""

import csv
import itertools
from collections import Counter, defaultdict
from pathlib import Path

root = Path(__file__).resolve().parents[1]
arms = ["DEMAND", "V08", "ECONOMY", "COVERAGE"]
cases = ["STABLE", "LATER", "EARLIER", "VOLATILE"]
modes = ["false", "true"]
totals = defaultdict(Counter)
seen = {}
with (root / "verification/prefetch-holdout.csv").open() as stream:
    for row in csv.DictReader(stream):
        key = int(row.pop("seed")), row.pop("pattern"), row.pop("push")
        arm = row.pop("arm")
        counts = Counter({k: int(v) for k, v in row.items()})
        assert min(counts.values()) >= 0
        assert counts["reads"] == 4 * counts["visits"]
        assert counts["fresh_openings"] <= counts["opening_hits"] <= counts["visits"]
        assert counts["calls"] == sum(
            counts[k] for k in ("foreground", "preloads", "background")
        )
        assert key[2] == "false" or counts["stale_reads"] == 0
        assert (*key, arm) not in seen
        seen[(*key, arm)] = counts["visits"]
        totals[key[2], arm].update(counts)

assert set(seen) == set(itertools.product(range(902, 907), cases, modes, arms))
for key in itertools.product(range(902, 907), cases, modes):
    assert len({seen[(*key, arm)] for arm in arms}) == 1

print("### Synthetic prefetch comparison, seeds 902–906\n")
print(
    "| Push | Policy | Calls | vs v0.8 | Fresh openings | Fresh share | Stale reads |"
)
print("|---|---|---:|---:|---:|---:|---:|")
for mode, arm in itertools.product(modes, arms):
    data = totals[mode, arm]
    delta = data["calls"] / totals[mode, "V08"]["calls"] - 1
    fresh = data["fresh_openings"]
    visits = data["visits"]
    print(
        f"| {mode} | {arm} | {data['calls']} | {delta:+.2%} | {fresh}/{visits} "
        f"| {fresh / visits:.2%} | {data['stale_reads']} |"
    )
