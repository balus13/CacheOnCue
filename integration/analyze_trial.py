"""Read-only JSON report for RC22+ trial directories. Exit 0 verified, 2 partial, 1 invalid."""

import csv
import latency
import trial_identity
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def analyze(root):
    build = root / "build"
    state = (build / "soak.status").read_text().split()
    require(state and state[0] in ("started", "verified", "failed"), "invalid status")
    cycles = int(dict(x.split("=", 1) for x in state[1:])["cycles"])
    require(1 <= cycles <= 2160, "invalid cycles")
    path = build / "stack.csv"
    raw = path.read_bytes() if path.exists() else b""
    complete = state[0] == "verified"
    if not complete:
        raw = raw[: raw.rfind(b"\n") + 1]
    rows = list(csv.DictReader(io.StringIO(raw.decode())))
    expected = cycles * 12
    require(len(rows) <= expected, "excess intervals")
    for i, row in enumerate(rows):
        phase = ("healthy", "outage", "recovered")[i // 2 % 3]
        rate = (30, 120)[i % 2]
        require(
            (row["reuse"], row["phase"], int(row["rps"]))
            == (("0s", "250ms")[i // (6 * cycles)], phase, rate),
            f"sequence at interval {i + 1}",
        )
        require(int(row["offered"]) == rate * 10, f"load at interval {i + 1}")
    report = dict(
        status="partial",
        cycles=cycles,
        intervals=len(rows),
        expected=expected,
        progress_percent=round(100 * len(rows) / expected, 3),
    )
    for key in ("reads", "offered", "errors", "timeouts", "source"):
        require(all(int(r[key]) >= 0 for r in rows), key)
        report[key] = sum(int(r[key]) for r in rows)
    report["slowest_percent"] = latency.summarize(rows)
    report["phases"] = {}
    for phase in ("healthy", "outage", "recovered"):
        group = [r for r in rows if r["phase"] == phase]
        report["phases"][phase] = dict(
            reads=sum(int(r["reads"]) for r in group),
            slowest_percent=latency.summarize(group),
            worst_interval_p99_ms=max(
                (float(r["scheduled_p99_ms"]) for r in group), default=None
            ),
        )
    marker = root / "status"
    outer = marker.read_text().strip() if marker.is_file() else ""
    if (
        state[0] == "failed"
        or outer == "failed"
        or any(report[k] for k in ("errors", "timeouts", "source"))
    ):
        return dict(report, status="failed")
    if complete:
        require(len(rows) == expected, "incomplete verified trial")
        digest = hashlib.sha256(raw).hexdigest()
        checksum = root / "stack.sha256"
        if checksum.exists():
            require(
                checksum.read_text().split() == [digest, "build/stack.csv"],
                "bad checksum",
            )
        if marker.exists():
            if outer == "started":
                return report
            require(
                checksum.exists()
                and (cycles, outer)
                in ((1, "verified --smoke"), (720, "verified --day")),
                "launcher status mismatch",
            )
        with tempfile.TemporaryDirectory() as tmp:
            copy = Path(tmp, "build")
            copy.mkdir()
            (copy / "stack.csv").write_bytes(raw)
            result = subprocess.run(
                [sys.executable, Path(__file__).resolve().with_name("verify_soak.py")],
                env=dict(os.environ, CACHEONCUE_SOAK_CYCLES=str(cycles)),
                cwd=tmp,
                capture_output=True,
            )
            require(result.returncode == 0, "trial validator rejected snapshot")
        report.update(
            status="verified", sha256=digest, checksum_checked=checksum.exists()
        )
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trial", type=Path)
    parser.add_argument(
        "--require-day",
        action="store_true",
        help="Require this installed candidate and a full day",
    )
    args = parser.parse_args()
    try:
        data = analyze(args.trial)
        if args.require_day:
            data["candidate"] = trial_identity.check_day(
                Path(__file__).resolve().parents[1], args.trial, data
            )
        print(json.dumps(data, indent=2, allow_nan=False))
    except (OSError, ValueError, KeyError, IndexError, TypeError, csv.Error) as exc:
        print(json.dumps(dict(status="invalid", reason=str(exc))))
        sys.exit(1)
    sys.exit({"verified": 0, "failed": 1, "partial": 2}[data["status"]])
