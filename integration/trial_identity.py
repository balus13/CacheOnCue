"""Bind a local trial to a concrete demo installation, harness and completed CSV."""

import hashlib
import json


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def identify(root):
    version = (root / "VERSION").read_text().strip()
    directory = root / "examples/spring/build/install/cacheoncue-demo/lib"
    jars = sorted(directory.glob("*.jar"))
    required = {
        "cacheoncue-demo.jar",
        *(f"cacheoncue-{m}-{version}.jar" for m in ("api", "core", "storage")),
    }
    names = {p.name for p in jars if p.name.startswith("cacheoncue-")}
    starters = {
        f"cacheoncue-{s}-{version}.jar"
        for s in ("spring-boot-starter", "spring-boot4-starter")
    }
    if not required <= names or len(names - required) != 1 or not names & starters:
        raise ValueError("Incomplete, mixed or outdated demo installation")
    files = [
        root / "integration" / f"{module}.py"
        for module in (
            "trial_identity",
            "soak",
            "probe",
            "stack_load",
            "latency",
            "verify_soak",
        )
    ]
    files.append(root / "examples/spring/check.py")
    return {
        "version": version,
        "files": {p.relative_to(root).as_posix(): digest(p) for p in jars + files},
    }


def save(root, initial, cycles, elapsed):
    if identify(root) != initial:
        raise ValueError("Trial inputs changed during execution")
    result = dict(
        initial, cycles=cycles, elapsed_ns=elapsed, csv=digest(root / "build/stack.csv")
    )
    with (root / "build/trial.json").open("x") as stream:
        json.dump(result, stream, indent=2, sort_keys=True)


def check_day(reference, trial, report):
    if report["status"] != "verified" or report["cycles"] != 720:
        raise ValueError("Expected a validated 720-cycle trial")
    evidence = json.loads((trial / "build/trial.json").read_text())
    if not isinstance(evidence, dict):
        raise ValueError("Invalid trial manifest")
    identity = identify(reference)
    if any(evidence.get(k) != v for k, v in identity.items()):
        raise ValueError("Candidate does not match the recorded installation")
    if evidence.get("cycles") != 720 or evidence.get("csv") != report["sha256"]:
        raise ValueError("Trial log differs from recorded evidence")
    duration = evidence.get("elapsed_ns")
    if type(duration) is not int or duration < 86400 * 10**9:
        raise ValueError("Less than 24 hours of elapsed trial time")
    if report.get("slowest_percent") is None:
        raise ValueError("Missing paired latency measurements")
    return dict(version=identity["version"], elapsed_seconds=duration / 10**9)
