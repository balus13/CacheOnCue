"""Replay trusted Verify shell steps in a disposable checkout. Requires PyYAML 6."""

import argparse
import os
from pathlib import Path
import subprocess
import tempfile

import yaml

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("java", choices=["17", "21"])
parser.add_argument("--list", action="store_true")
args = parser.parse_args()
job = yaml.safe_load((root / ".github/workflows/verify.yml").read_text())["jobs"][
    "test"
]
if job["strategy"]["matrix"]["java"] != [17, 21]:
    raise SystemExit("Review changed JDK matrix")
steps = []
for step in job["steps"]:
    if step.get("uses", "").startswith("actions/checkout@"):
        continue
    if set(step) - {"name", "run", "if", "working-directory"}:
        raise SystemExit("Unsupported step: " + str(step.keys()))
    condition = step.get("if")
    if condition not in (
        None,
        "matrix.java == 21",
        "github.event_name == 'push' && matrix.java == 21",
    ):
        raise SystemExit("Unsupported condition: " + str(condition))
    if condition and args.java != "21":
        continue
    script = step["run"].replace("${{ matrix.java }}", args.java)
    if "${{" in script:
        raise SystemExit("Unsupported expression")
    steps.append((step["name"], root / step.get("working-directory", "."), script))

if args.list:
    for name, _, _ in steps:
        print(name)
    raise SystemExit()
if subprocess.check_output(["git", "status", "--porcelain"], cwd=root):
    raise SystemExit("Use a clean, disposable checkout")
env = os.environ.copy()
env["TZ"] = "Asia/Tokyo" if args.java == "17" else "UTC"
env.setdefault("JAVA_HOME_" + args.java + "_X64", env.get("JAVA_HOME", ""))
env.setdefault("RUNNER_TOOL_CACHE", str(root / "build/tool-cache"))
(root / "build").mkdir(exist_ok=True)
env["GITHUB_STEP_SUMMARY"] = str(root / ("build/verify-" + args.java + ".md"))
Path(env["GITHUB_STEP_SUMMARY"]).write_text("")
with tempfile.TemporaryDirectory() as tmp:
    for key in ("GITHUB_ENV", "GITHUB_PATH"):
        env[key] = str(Path(tmp) / key)
    for name, cwd, script in steps:
        print("STEP", name, flush=True)
        for key in ("GITHUB_ENV", "GITHUB_PATH"):
            Path(env[key]).write_text("")
        subprocess.run(
            ["bash", "-eo", "pipefail", "-c", script], cwd=cwd, env=env, check=True
        )
        for line in Path(env["GITHUB_ENV"]).read_text().splitlines():
            key, value = line.split("=", 1)
            env[key] = value
        for line in Path(env["GITHUB_PATH"]).read_text().splitlines():
            env["PATH"] = line + os.pathsep + env["PATH"]
        if name == "Use preinstalled JDK":
            version = subprocess.check_output(["javac", "-version"], env=env, text=True)
            if version.split()[1].split(".")[0] != args.java:
                raise SystemExit("Incorrect JDK: " + version)
print("PASS Verify", args.java, len(steps))
