"""Validate population counts and measured window samples before rendering a report."""

import argparse
import csv
from pathlib import Path
from statistics import median

ARMS = ("TTL", "SWR", "FIXED", "ADAPTIVE")
PHASES = ("normal", "slow", "recovery")
RANKS = ("p50_ns", "p95_ns", "p99_ns", "p999_ns", "max_ns")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def rows(path):
    with path.open(newline="", encoding="utf-8") as stream:
        for i, row in enumerate(csv.DictReader(stream), 2):
            converted = {
                k: v if k in ("arm", "phase", "push") else int(v)
                for k, v in row.items()
            }
            require(
                all(v >= 0 for v in converted.values() if isinstance(v, int)),
                f"Negative counter in {path} line {i}",
            )
            yield converted


def population(path, verify):
    data = list(rows(path))
    keys = {(r["source"], r["arm"]) for r in data}
    require(
        len(data) == 28 and keys == {(i, a) for i in range(1, 8) for a in ARMS},
        "Missing or duplicate study row",
    )
    count = sum(r["visits"] for r in data if r["arm"] == "TTL")
    require(
        7 <= count <= 4_000_000 and (not verify or count == 4_000_000),
        "Population size",
    )
    for r in data:
        n, a, source = r["visits"], r["arm"], r["source"]
        require(
            r["seed"] == 1501
            and n == (count - source) // 7 + 1
            and r["reads"] == n * 3,
            "Unpaired workload",
        )
        require(
            r["push"] == str(source % 2 == 1).lower()
            and (source % 2 == 0 or r["stale_reads"] == 0),
            "Invalidation mismatch",
        )
        require(
            r["fresh"] + r["stale_open"] <= n
            and r["stale_open"] <= r["stale_reads"] <= r["reads"] - r["foreground"],
            "Invalid hit counts",
        )
        require(
            r["calls"] == r["foreground"] + r["preloads"] + r["background"]
            and 0 < r["peak_hour"] <= r["calls"],
            "Source accounting",
        )
        require(
            r["preloads"] <= n
            and (a != "FIXED" or r["preloads"] == n)
            and (
                a not in ARMS[:2] or r["preloads"] == r["fresh"] == r["stale_open"] == 0
            ),
            "Preparation count",
        )
    yield f"## {count:,} distinct keys per policy · seed 1501"
    yield ""
    yield "| Policy | Fresh cached opens | Stale opens | Stale reads / all reads | Blocking calls | Preloads | Background | All calls | Largest source-hour |"
    yield "|---|---:|---:|---:|---:|---:|---:|---:|---:|"
    for arm in ARMS:
        group = [r for r in data if r["arm"] == arm]

        def total(k):
            return sum(r[k] for r in group)

        yield (
            f"| {arm} | {total('fresh') / count:.2%} | {total('stale_open') / count:.2%} | "
            f"{total('stale_reads'):,} / {count * 3:,} | {total('foreground'):,} | "
            f"{total('preloads'):,} | {total('background'):,} | {total('calls'):,} | "
            f"{max(r['peak_hour'] for r in group):,} |"
        )
    yield ""
    yield "First opens without a cached response block. The largest source-hour is the maximum for one source in one modeled UTC hour."


def soak(path, verify):
    data = list(rows(path))
    n = len(data) // 7
    require(
        3 <= n <= 360 and n % 3 == 0 and len(data) == n * 7 and (not verify or n == 30),
        "Incomplete run",
    )
    elapsed = 0
    for w in range(n):
        group = [r for r in data if r["window"] == w]
        require(
            len(group) == 7 and {r["source"] for r in group} == set(range(1, 8)),
            "Missing or duplicate link",
        )
        duration = group[0]["elapsed_ns"]
        require(duration >= (10 if verify else 1) * 10**9, "Short window")
        elapsed += duration
        for r in group:
            phase = PHASES[w * 3 // n]
            delay = 80 if phase == "slow" and r["source"] == 7 else 2 * r["source"]
            require(
                r["phase"] == phase
                and r["elapsed_ns"] == duration
                and r["delay_ms"] == delay
                and 0 < r["calls"] <= r["reads"],
                "Invalid window",
            )
            values = [r[k] for k in RANKS]
            require(
                values == sorted(values) and values[-1] <= duration, "Invalid ranks"
            )
    reads = sum(r["reads"] for r in data)
    seconds = elapsed / 1e9
    yield ""
    yield "## Separate in-memory JVM run"
    yield ""
    yield (
        f"{reads:,} reads in {seconds:.2f} measured seconds across seven sources "
        f"({reads / seconds:,.0f} reads/s including drain)."
    )
    yield ""
    yield f"Source 7 latency in ms. Each cell is the median of {n // 3} window percentiles."
    yield ""
    yield "| Phase | Injected delay (ms) | p50 | p95 | p99 | p99.9 |"
    yield "|---|---:|---:|---:|---:|---:|"
    for phase in PHASES:
        group = [r for r in data if r["source"] == 7 and r["phase"] == phase]
        cells = [f"{median(r[k] for r in group) / 1e6:.5f}" for k in RANKS[:-1]]
        yield f"| {phase} | {group[0]['delay_ms']} | " + " | ".join(cells) + " |"
    yield ""
    yield "Median window p99 by source in ms"
    yield ""
    yield "| Source | Normal | Slow phase | Recovery |"
    yield "|---|---:|---:|---:|"
    for source in range(1, 8):
        cells = []
        for phase in PHASES:
            rank = median(
                r["p99_ns"]
                for r in data
                if r["source"] == source and r["phase"] == phase
            )
            cells.append(f"{rank / 1e6:.3f}")
        yield f"| {source} | " + " | ".join(cells) + " |"
    yield ""
    yield "Synthetic closed-loop measurements exclude warmup and inter-window reporting. They do not predict service latency or capacity."


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--verify", action="store_true")
    args = parser.parse_args()
    folder = args.directory
    lines = [
        "# CacheOnCue readiness measurements",
        "",
        *population(folder / "population.csv", args.verify),
        *soak(folder / "soak.csv", args.verify),
    ]
    report = "\n".join(lines) + "\n"
    target = folder / "report.md"
    if args.verify:
        require(target.read_text(encoding="utf-8") == report, "Report drift")
    else:
        target.write_text(report, encoding="utf-8")
