"""Run serial Apple Silicon trials or revalidate their files from a trusted checkout."""

import argparse
import hashlib
import json
from pathlib import Path
import platform
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "integration"))
from analyze_trial import analyze
from trial_identity import check_day

MODES = ("smoke", "notebook", "compose", "day")


def require(value, message):
    if not value:
        raise ValueError(message)


def head():
    return subprocess.check_output(
        ["git", "rev-parse", "HEAD"], cwd=ROOT, text=True
    ).strip()


def inspect(path, mode, revision):
    require(
        (path / "status").read_text().strip() == "verified --" + mode,
        "missing completion",
    )
    log = (path / "report.log").read_bytes()
    require(
        log.splitlines()[0] == f"revision={revision} mode=--{mode}".encode(),
        "wrong revision or mode",
    )
    require(
        (path / "VERSION").read_bytes() == (ROOT / "VERSION").read_bytes(),
        "wrong version",
    )
    result = {"log_sha256": hashlib.sha256(log).hexdigest()}
    if mode == "notebook":
        require(b"PASS Jupyter tutorial 5 code cells" in log, "notebook incomplete")
    elif mode == "compose":
        require(
            b"PASS Spring Boot degraded" in log
            and b"PASS Spring Boot down" in log
            and log.count(b"PASS Spring Boot ready") >= 2,
            "missing recovery",
        )
    else:
        report = analyze(path)
        cycles = 720 if mode == "day" else 1
        require(
            report["status"] == "verified"
            and report["cycles"] == cycles
            and report["checksum_checked"]
            and report["reads"] == 9000 * cycles,
            "incomplete load",
        )
        for name in (
            "trial_identity",
            "soak",
            "probe",
            "stack_load",
            "latency",
            "verify_soak",
        ):
            rel = Path("integration", name + ".py")
            require(
                (ROOT / rel).read_bytes() == (path / rel).read_bytes(),
                "harness changed",
            )
        if mode == "day":
            result.update(check_day(path, path, report))
        result.update(
            {
                k: report[k]
                for k in ("reads", "cycles", "sha256", "errors", "timeouts", "source")
            }
        )
    return result


def stage(mode, revision, output):
    require(head() == revision, "checkout changed")
    path = None
    with (output / (mode + ".log")).open("x") as log:
        with subprocess.Popen(
            ["bash", "scripts/verify-macos.sh", "--" + mode],
            cwd=ROOT,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
        ) as proc:
            for line in proc.stdout:
                print(line, end="", flush=True)
                log.write(line)
                log.flush()
                if line.startswith("Private trial: ") and path is None:
                    path = Path(line[len("Private trial: ") :].strip())
        require(
            proc.returncode == 0 and path is not None,
            f"launcher exit {proc.returncode}",
        )
    return path


def review(directory, revision, run=False):
    file = directory / "summary.json"
    prior = {} if run else json.loads(file.read_text())
    if not run:
        require(
            prior["revision"] == revision and prior["status"] == "verified",
            "wrong or incomplete suite",
        )
    items = {}
    result = dict(revision=revision, stages=items, status="partial", scope="macOS only")

    def save():
        if run:
            temp = file.with_suffix(".tmp")
            temp.write_text(json.dumps(result, indent=2) + "\n")
            temp.replace(file)

    save()
    for mode in MODES:
        try:
            if mode == "day":
                require(
                    items["smoke"]["status"] == "verified", "smoke prerequisite failed"
                )
            path = (
                stage(mode, revision, directory)
                if run
                else Path(prior["stages"][mode]["path"])
            )
            item = dict(
                path=str(path), status="verified", **inspect(path, mode, revision)
            )
            if not run:
                require(item == prior["stages"][mode], "evidence changed")
            items[mode] = item
        except (
            OSError,
            ValueError,
            TypeError,
            IndexError,
            KeyError,
            subprocess.SubprocessError,
        ) as exc:
            items[mode] = dict(status="failed", error=str(exc))
        save()
    ok = all(v["status"] == "verified" for v in items.values()) and head() == revision
    result["status"] = "verified" if ok else "failed"
    save()
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    options = parser.add_mutually_exclusive_group(required=True)
    options.add_argument("--run", action="store_true")
    options.add_argument("--review", type=Path)
    args = parser.parse_args()
    if args.run and (platform.system(), platform.machine()) != ("Darwin", "arm64"):
        parser.error("Use a native Apple Silicon terminal")
    output = (
        Path(tempfile.mkdtemp(prefix="CacheOnCue-suite-", dir=Path.home()))
        if args.run
        else args.review
    )
    print("Suite directory", output, flush=True)
    try:
        data = review(output, head(), args.run)
    except (OSError, ValueError, KeyError, TypeError) as err:
        parser.error(str(err))
    print(json.dumps(data, indent=2))
    sys.exit(0 if data["status"] == "verified" else 1)
