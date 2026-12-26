"""Check reviewed implementation files, consumer versions and private package payloads."""

import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import tomllib
import xml.etree.ElementTree as ET
import zipfile

root = Path(__file__).resolve().parents[1]
version = (root / "VERSION").read_text().strip()


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def read(name):
    return (root / name).read_text()


def verify_sources():
    require(
        re.fullmatch(r"3\.\d+\.\d+(?:-RC[1-9]\d*)?", version),
        "Unexpected candidate version",
    )
    go_version = read("go/VERSION").strip()
    require(re.fullmatch(r"2\.\d+\.\d+", go_version), "Expected a Go v2 version")
    require(f"go/v2@v{go_version}" in read("docs/go.md"), "Go consumer guide")
    require(f"Go SDK {go_version}" in read("RELEASE.md"), "Go release metadata")
    baseline = json.loads(read("verification/sdk-v2.json"))
    for name, expected in baseline.items():
        actual = subprocess.check_output(
            ["git", "hash-object", name], cwd=root, text=True
        ).strip()
        require(
            actual == expected,
            f"Review SDK change before updating the baseline: {name}",
        )
    sources = set()
    for pattern in (
        "typescript/src/**/*.ts",
        "go/*.go",
        "python/src/cacheoncue/**/*.py",
        "dotnet/CacheOnCue/*.cs",
    ):
        sources.update(
            p.relative_to(root).as_posix()
            for p in root.glob(pattern)
            if not p.name.endswith("_test.go")
        )
    require(
        sources == {p for p in baseline if p.endswith((".go", ".py", ".ts", ".cs"))},
        "SDK source inventory changed",
    )
    project = tomllib.loads(read("python/pyproject.toml"))["project"]
    require(
        project["version"] == version
        and "Private :: Do Not Upload" in project["classifiers"],
        "Python package",
    )
    for folder in ("typescript", "examples/nestjs"):
        manifest = json.loads(read(folder + "/package.json"))
        lock = json.loads(read(folder + "/package-lock.json"))
        require(
            manifest["private"] is True
            and manifest["version"]
            == version
            == lock["version"]
            == lock["packages"][""]["version"],
            folder,
        )
    require(
        read("go/go.mod").splitlines()[0]
        == "module github.com/balus13/CacheOnCue/go/v2",
        "Go module",
    )
    require(
        ET.fromstring(read("dotnet/CacheOnCue/CacheOnCue.csproj")).findtext(
            ".//Version"
        )
        == version,
        ".NET version",
    )
    for path in ("dotnet/Checks/Checks.csproj", "examples/aspnet/Inventory.csproj"):
        item = ET.fromstring(read(path)).find(
            ".//PackageReference[@Include='CacheOnCue']"
        )
        require(item is not None and item.get("Version") == "[" + version + "]", path)
    print("PASS reviewed SDK sources, JVM baseline, protocol and consumer versions")


def verify_packages():
    python_version = version.replace("-RC", "rc")
    wheel = root / f"build/python/cacheoncue-{python_version}-py3-none-any.whl"
    nupkg = root / f"dotnet/bin/CacheOnCue.{version}.nupkg"
    npm = root / f"typescript/build/cacheoncue-{version}.tgz"
    with zipfile.ZipFile(wheel) as z:
        require(
            z.testzip() is None
            and {
                "cacheoncue/__init__.py",
                "cacheoncue/py.typed",
                "cacheoncue/cache.py",
                "cacheoncue/planner.py",
            }
            <= set(z.namelist()),
            "Incomplete wheel",
        )
    with zipfile.ZipFile(nupkg) as z:
        expected = {"lib/net10.0/CacheOnCue.dll", "README.md", "NOTICE", "LICENSE"}
        missing = expected.difference(z.namelist())
        require(
            z.testzip() is None and not missing,
            f"Invalid NuGet package, missing {sorted(missing)}",
        )
        require(
            all(z.read(n) == (root / n).read_bytes() for n in ("NOTICE", "LICENSE")),
            "NuGet attribution mismatch",
        )
    with tarfile.open(npm) as z:
        names = set(z.getnames())
        require(
            all(
                "package/dist/" + part + ext in names
                for part in ("cache", "planner", "index")
                for ext in (".js", ".d.ts")
            ),
            "Missing npm runtime or declarations",
        )
        require(
            {"package/LICENSE", "package/NOTICE", "package/package.json"} <= names,
            "Missing npm notices",
        )
        require(
            json.load(z.extractfile("package/package.json"))["private"] is True,
            "npm publication guard",
        )
    packages = [wheel, nupkg, npm, root / f"build/CacheOnCue-{version}-source.zip"]
    lines = [
        hashlib.sha256(p.read_bytes()).hexdigest() + "  " + str(p.relative_to(root))
        for p in packages
    ]
    (root / "build/private-packages.sha256").write_text("\n".join(lines) + "\n")
    print("PASS local package inventory")
    print(*lines, sep="\n")


if __name__ == "__main__":
    verify_sources()
    if "--packages" in sys.argv:
        verify_packages()
