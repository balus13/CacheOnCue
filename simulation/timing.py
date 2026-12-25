"""Supplemental sensitivity study. The original comparison is unchanged."""

import compare as sim
from hashlib import sha256
import json

rows = []
for scenario in ("regular", "random", "tight", "churn"):
    for seed in range(1001, 1006):
        for region in range(7):
            inputs = sim.generate(seed, region, scenario)
            digest = sha256(json.dumps(inputs).encode()).hexdigest()
            for policy in ("R1Q", "R2Q", "R3Q", "DUAL_WINDOW_SHIFTED"):
                rows.append(
                    dict(
                        scenario=scenario,
                        seed=seed,
                        region="B" + str(region + 1),
                        trace=digest,
                        policy=policy,
                        **sim.simulate(inputs, region, scenario, policy),
                    )
                )
assert len(rows) == 560
sim.write("timing_regions.csv", rows)
summary = []
for scenario in ("regular", "random", "tight", "churn"):
    for policy in ("R1Q", "R2Q", "R3Q", "DUAL_WINDOW_SHIFTED"):
        selected = [
            x for x in rows if x["scenario"] == scenario and x["policy"] == policy
        ]
        sums = {
            k: sum(x[k] for x in selected)
            for k in (
                "visits",
                "fast_correct",
                "wrong",
                "attempts",
                "prefetch",
                "skipped",
            )
        }
        assert sums["visits"] == 6580
        summary.append(
            dict(
                scenario=scenario,
                policy=policy,
                **sums,
                success_pct=round(100 * sums["fast_correct"] / sums["visits"], 3),
            )
        )
sim.write("timing_summary.csv", summary)
print("Timing PASS 560 regional rows, 140 matched inputs")
