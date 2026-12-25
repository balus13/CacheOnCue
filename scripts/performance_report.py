"""Validate a synthetic replay and render the Markdown report used locally and in CI."""

import csv
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
work = root / "build/performance"


def rows(name):
    with (work / name).open() as f:
        return list(csv.DictReader(f))


def require(ok, cause):
    if not ok:
        raise ValueError(cause)


def pct(x):
    return f"{float(x):.2%}" if x else "—"


seed = int((work / "seed.txt").read_text())
comparison = rows("comparison.csv")
latency = rows("latency.csv")
names = {"CACHE_ASIDE", "TTL", "SWR", "CACHEONCUE", "CACHEONCUE_PUSH"}
require(len(comparison) == 10, "Missing experiments")
lines = [
    "# CacheOnCue performance report",
    "",
    f"Synthetic seed {seed} · 420 accounts · 7 sources · 6 months",
    "",
    "The two scenarios share visits and changes. Drift shifts visits three days later in months 4–6.",
    "Cache-Aside and CacheOnCue Push receive immediate invalidations. Other policies receive none.",
    "First hit counts the opening read per visit. Fresh first hits also match the source version.",
    "Reduction uses one source call per read as its baseline and includes all background work.",
    "",
]
for scenario in ("stable", "drift"):
    subset = [r for r in comparison if r["scenario"] == scenario]
    require({r["strategy"] for r in subset} == names, "Strategy mismatch")
    require(len({(r["reads"], r["visits"]) for r in subset}) == 1, "Unequal workloads")
    lines += [
        f"## {scenario.title()} demand",
        "",
        f"{subset[0]['reads']} reads across {subset[0]['visits']} visits per policy.",
        "",
        "| Policy | Hits | First hits | Fresh first hits | Stale reads | Source calls | Reduction | Forecast ±1 day |",
        "|---|---:|---:|---:|---:|---:|---:|---:|",
    ]
    for row in subset:
        strategy = row["strategy"]
        n = {
            k: int(row[k])
            for k in (
                "reads",
                "visits",
                "first_hits",
                "fresh_first",
                "hits",
                "stale",
                "foreground",
                "preloads",
                "background",
                "source_calls",
            )
        }
        require(
            n["source_calls"] == n["foreground"] + n["preloads"] + n["background"],
            "Missing source calls",
        )
        require(
            0 <= n["fresh_first"] <= n["first_hits"] <= n["visits"],
            "Invalid first hits",
        )
        require(n["reads"] == n["hits"] + n["foreground"], "Missing reads")
        if strategy in ("CACHE_ASIDE", "CACHEONCUE_PUSH"):
            require(n["stale"] == 0, "Unexpected stale read after push")
        fields = [
            strategy,
            pct(row["hit_ratio"]),
            pct(row["first_hit_ratio"]),
            pct(row["fresh_first_ratio"]),
            pct(row["stale_ratio"]),
            row["source_calls"],
            pct(row["reduction_vs_uncached"]),
            pct(row["within_one_day"]),
        ]
        lines.append("| " + " | ".join(fields) + " |")
        scrape = (work / f"{scenario}-{strategy}.prom").read_text()
        for metric in (
            "calls_total",
            "lookups_total",
            "duration_seconds_bucket",
            "predictions_total",
        ):
            require(f"cacheoncue_{metric}{{" in scrape, f"Missing metric {metric}")
    lines.append("")

lines += [
    "## Measured read latency",
    "",
    "Separate in-memory run with a simulated 3 ms source delay. Timing varies by host.",
    "Each run warms 1,024 keys before timing 12,000 reads from a 2,048-key set.",
    "",
    "| Workers | Source calls | P50 ms | P95 ms | P99 ms | P99.9 ms |",
    "|---:|---:|---:|---:|---:|---:|",
]
require([r["workers"] for r in latency] == ["8", "32"], "Missing load profiles")
for row in latency:
    times = [int(row[k]) for k in ("p50_ns", "p95_ns", "p99_ns", "p999_ns")]
    require(
        times == sorted(times) and int(row["reads"]) == 12000, "Invalid latency sample"
    )
    lines.append(
        "| "
        + " | ".join(
            [row["workers"], row["source_calls"]] + [f"{v / 1e6:.4f}" for v in times]
        )
        + " |"
    )
lines += [
    "",
    "These measurements describe synthetic workloads on this runner only.",
    "",
]
for dashboard in ("runtime", "forecast", "decisions"):
    doc = json.loads((root / f"observability/grafana/{dashboard}.json").read_text())
    require(len(doc["panels"]) == 6, "Incomplete dashboard")
    for panel in doc["panels"]:
        for target in panel["targets"]:
            require("cacheoncue_" in target["expr"], "Missing query")
(work / "report.md").write_text("\n".join(lines))
print("PASS performance report, 10 replays, 2 load profiles and 18 dashboard panels")
