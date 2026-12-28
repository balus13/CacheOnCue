"""Run the original non-JVM consumer tests against the current SDKs in isolation."""

from pathlib import Path
import os
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
PREVIOUS = "cbac9163b512095238f341bd2a59ff74f1c8147b"


def replay(work):
    def run(*args, folder=work, **env):
        subprocess.run(args, cwd=folder, env={**os.environ, **env}, check=True)

    def restore(*patterns):
        files = subprocess.check_output(
            ["git", "ls-tree", "-r", "--name-only", PREVIOUS, "--", *patterns],
            cwd=ROOT,
            text=True,
        )
        for name in files.splitlines():
            path = work / name
            path.parent.mkdir(exist_ok=True, parents=True)
            path.write_bytes(
                subprocess.check_output(["git", "show", f"{PREVIOUS}:{name}"], cwd=ROOT)
            )

    restore(
        "conformance",
        "examples/engine",
        "examples/python",
        "python/tests",
        "typescript/test",
        "dotnet/Checks",
        "go",
    )
    run(
        sys.executable,
        "-m",
        "unittest",
        "discover",
        "-s",
        "python/tests",
        PYTHONPATH=str(ROOT / "python/src"),
    )
    for name in ("cache.go", "planner.go", "go.mod"):
        shutil.copyfile(ROOT / "go" / name, work / "go" / name)
    run("go", "test", "-race", "./...", folder=work / "go", GOWORK="off", GOPROXY="off")
    ts = work / "typescript"
    shutil.copytree(ROOT / "typescript/dist", ts / "dist")
    shutil.copyfile(ROOT / "typescript/package.json", ts / "package.json")
    run("node", "--test", "test/cache.test.mjs", "test/planner.test.mjs", folder=ts)
    version = (ROOT / "VERSION").read_text().strip()
    checks = work / "dotnet/Checks/Checks.csproj"
    original = checks.read_text()
    if original.count('Version="[2.20.0]"') != 1:
        raise ValueError("Unexpected legacy .NET reference")
    checks.write_text(original.replace('Version="[2.20.0]"', f'Version="[{version}]"'))
    packages = str(work / "packages")
    run(
        "dotnet",
        "restore",
        checks,
        "--source",
        ROOT / "dotnet/bin",
        NUGET_PACKAGES=packages,
    )
    run("dotnet", "run", "--no-restore", "--project", checks, NUGET_PACKAGES=packages)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder:
        replay(Path(folder))
    print("PASS 2.20.0 tests with the current Python, Go, TypeScript and C# SDKs")
