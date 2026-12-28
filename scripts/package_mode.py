"""Check version bindings or export an isolated local SDK build. Never upload."""

import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import tomllib
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BLOCK = "Private :: Do Not Upload"
DOTNET = (
    "dotnet/CacheOnCue/CacheOnCue.csproj",
    "dotnet/Checks/Checks.csproj",
    "examples/aspnet/Inventory.csproj",
)
GRADLE = (
    "examples/java/build.gradle",
    "examples/consumer/build.gradle",
    "examples/spring/build.gradle",
)
NODE = ("typescript", "examples/nestjs")


def check(root, release=False):
    version = (root / "VERSION").read_text().strip()
    if not re.fullmatch(
        r"3\.\d+\.\d+" + ("" if release else r"(?:-RC[1-9]\d*)?"), version
    ):
        raise ValueError("Unexpected VERSION")

    def same(value, path):
        if value != version:
            raise ValueError(f"Version mismatch in {path}")

    project = tomllib.loads((root / "python/pyproject.toml").read_text())["project"]
    same(project["version"], "python")
    if (
        project["name"] != "cacheoncue"
        or (BLOCK in project.get("classifiers", [])) == release
    ):
        raise ValueError("Python distribution mode")
    for folder in NODE:
        manifest = json.loads((root / folder / "package.json").read_text())
        lock = json.loads((root / folder / "package-lock.json").read_text())
        for source in (manifest, lock, lock["packages"][""]):
            same(source["version"], folder)
        if manifest.get("private") is not (folder != "typescript" or not release):
            raise ValueError(f"Unexpected distribution mode in {folder}")
        if folder == "typescript" and manifest["name"] != "cacheoncue":
            raise ValueError("Unexpected package name")
        if folder == "examples/nestjs":
            same(lock["packages"]["node_modules/cacheoncue"]["version"], folder)
    same(ET.parse(root / DOTNET[0]).findtext(".//Version"), DOTNET[0])
    for path in DOTNET[1:]:
        if (
            ET.parse(root / path)
            .find(".//PackageReference[@Include='CacheOnCue']")
            .get("Version")
            != f"[{version}]"
        ):
            raise ValueError(f"Version mismatch in {path}")
    for path in GRADLE:
        text = (root / path).read_text()
        values = re.findall(
            r"(?:io\.github\.balus13\.cacheoncue:[\w-]+:|def cacheVersion = ')([0-9][^'\"]*)",
            text,
        )
        if not values or set(values) != {version}:
            raise ValueError(f"Review Gradle references in {path}")
    if (
        f'appVersion: "{version}"'
        not in (root / "deploy/cacheoncue/Chart.yaml").read_text().splitlines()
    ):
        raise ValueError("Helm application version mismatch")
    return version


def configure(root, release):
    current = check(root)
    if release:
        stable = current.split("-RC")[0]
        for path in (
            *DOTNET,
            *GRADLE,
            "deploy/cacheoncue/Chart.yaml",
            "python/pyproject.toml",
        ):
            file = root / path
            file.write_text(file.read_text().replace(current, stable))
        py = root / "python/pyproject.toml"
        py.write_text(
            py.read_text().replace(f'classifiers = ["{BLOCK}"]', "classifiers = []")
        )
        for folder in NODE:
            for name in ("package.json", "package-lock.json"):
                file = root / folder / name
                data = json.loads(file.read_text())
                data["version"] = stable
                if name == "package-lock.json":
                    data["packages"][""]["version"] = stable
                    if folder == "examples/nestjs":
                        data["packages"]["node_modules/cacheoncue"]["version"] = stable
                elif folder == "typescript":
                    data["private"] = False
                file.write_text(json.dumps(data, indent=2) + "\n")
        (root / "VERSION").write_text(stable + "\n")
    return check(root, release)


def export(mode):
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=ROOT)

    if git("status", "--porcelain", "--untracked-files=normal"):
        raise ValueError("Use a clean checkout")
    revision = git("rev-parse", "HEAD").decode().strip()
    build = ROOT / "build"
    build.mkdir(exist_ok=True)
    if build.is_symlink():
        raise ValueError("Unexpected build symlink")
    dest = Path(tempfile.mkdtemp(prefix=f"sdk-{mode}-", dir=build))
    try:
        git("checkout-index", "--all", "--prefix=" + str(dest) + "/")
        if git("rev-parse", "HEAD").decode().strip() != revision or git(
            "diff", "--cached", "--name-only", revision
        ):
            raise ValueError("Source moved during export")
        version = configure(dest, mode == "release")
        print(f"Local {mode} SDK inputs {version} from {revision}")
        print(dest)
    except Exception:
        shutil.rmtree(dest)
        raise


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--export", choices=["preview", "release"])
    args = parser.parse_args()
    if args.export:
        export(args.export)
    else:
        print("PASS protected package inputs", check(ROOT))
