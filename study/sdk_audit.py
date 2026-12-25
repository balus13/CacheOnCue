"""Run the same bounded workload in six separate processes and retain every sample."""

import csv
import os
from pathlib import Path
from statistics import median
import sys

out = Path(sys.argv[1])
commands = {
    "Kotlin": [Path("consumer.path").read_text().strip()],
    "Java": [Path("java.path").read_text().strip()],
    "Python": [sys.executable, "study/load.py"],
    "Go": ["build/load"],
    "TypeScript": ["node", "study/load.mjs"],
    "CSharp": ["dotnet", "dotnet/Checks/bin/Release/net10.0/Checks.dll"],
}
wide = os.getenv("WIDE") == "yes"
levels = [128, 256, 512, 1024] if wide else [1, 8, 32, 64]
if wide:
    out = out / "wide"
    out.mkdir(exist_ok=True)
trials = int(os.getenv("TRIALS", "3"))
if trials < 1:
    raise ValueError("Expected a positive trial count")
rows = []
names = list(commands)
for trial in range(trials):
    offset = trial * 2 % len(names)
    order = names[offset:] + names[:offset]
    for name in order:
        with open("sample.log", "w+") as log:
            pid = os.fork()
            if pid == 0:
                os.dup2(log.fileno(), 1)
                os.execvp(commands[name][0], commands[name])
            _, status, usage = os.wait4(pid, 0)
            log.seek(0)
            lines = [line.split() for line in log if line.startswith("LOAD ")]
        if status or len(lines) != len(levels):
            raise RuntimeError(f"{name} process failed or returned incomplete results")
        for fields, n in zip(lines, levels):
            _, label, workers, calls, ns, p50, p95, p99 = fields
            if (label, int(workers), int(calls)) != (name, n, 50 * n):
                raise ValueError(fields)
            if not (0 <= int(p50) <= int(p95) <= int(p99) <= int(ns)):
                raise ValueError(fields)
            rows.append(
                (
                    name,
                    n,
                    trial + 1,
                    int(calls),
                    int(ns),
                    int(p50),
                    int(p95),
                    int(p99),
                    usage.ru_maxrss,
                    n * 500 * 1e9 / int(ns),
                )
            )
        with (out / "progress.csv").open(
            "a" if trial or name != order[0] else "w"
        ) as progress:
            csv.writer(progress, lineterminator="\n").writerows(rows[-len(levels) :])
        print("PASS", name, trial + 1, flush=True)

with (out / "sdk-load.csv").open("w", newline="") as f:
    writer = csv.writer(f, lineterminator="\n")
    writer.writerow(
        "sdk workers trial calls ns p50_ns p95_ns p99_ns process_peak_kib ops_s".split()
    )
    writer.writerows(rows)
with (out / "sdk-summary.md").open("w") as f:
    print("| SDK | Workers | Reads/s | p50 µs | p95 ms | p99 ms | Peak MiB |", file=f)
    print("| --- | ---: | ---: | ---: | ---: | ---: | ---: |", file=f)
    for n in levels:
        for name in names:
            group = [r for r in rows if r[:2] == (name, n)]

            def mid(i):
                return median(r[i] for r in group)

            print(
                f"| {name} | {n} | {mid(9):.0f} | {mid(5) / 1e3:.2f} | {mid(6) / 1e6:.2f} "
                f"| {mid(7) / 1e6:.2f} | {mid(8) / 1024:.1f} |",
                file=f,
            )
