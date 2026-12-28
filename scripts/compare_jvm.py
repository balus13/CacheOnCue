"""Compare public JVM declarations with a previously built checkout, including nested classes."""

import os
from pathlib import Path
import subprocess
import sys
import zipfile

from verify_candidate import MODULES

COMMON = set(MODULES) - {"spring-boot4-starter"}


def inventory(root, common):
    version = (root / "VERSION").read_text().strip()
    expected = COMMON if common else set(MODULES)
    paths = sorted(root.glob(f"framework/*/build/libs/*-{version}.jar"))
    if common:
        paths = [p for p in paths if p.parents[2].name in COMMON]
    actual = [p.parents[2].name for p in paths]
    if sorted(actual) != sorted(expected) or any(
        p.name != f"cacheoncue-{p.parents[2].name}-{version}.jar" for p in paths
    ):
        raise ValueError(
            f"Unexpected JVM inventory: expected {sorted(expected)}, found {actual}"
        )
    return paths


def members(root, common=False):
    jars = inventory(root, common)
    result = set()
    for jar in jars:
        with zipfile.ZipFile(jar) as archive:
            classes = sorted(
                p[:-6].replace("/", ".")
                for p in archive.namelist()
                if p.endswith(".class") and not p.startswith("META-INF/")
            )
        output = subprocess.check_output(
            [
                str(Path(os.environ["JAVA_HOME"]) / "bin/javap"),
                "-public",
                "-classpath",
                str(jar),
                *classes,
            ],
            text=True,
        )
        owner = None
        for line in output.splitlines():
            if line.endswith("{"):
                owner = (
                    (jar.parents[2].name, line[:-2])
                    if line.startswith("public ")
                    else None
                )
                if owner:
                    result.add((*owner, ""))
            elif line == "}":
                owner = None
            elif owner and line.strip():
                result.add((*owner, line.strip()))
    if not result:
        raise ValueError("Empty public surface")
    return result


if __name__ == "__main__":
    if len(sys.argv) < 2 or sys.argv[2:] not in ([], ["--common"]):
        raise SystemExit("Usage: compare_jvm.py PREVIOUS_CHECKOUT [--common]")
    common = sys.argv[2:] == ["--common"]
    before = members(Path(sys.argv[1]).resolve(), common)
    after = members(Path(__file__).resolve().parents[1], common)
    for item in sorted(after - before):
        print("ADDED", *item)
    for item in sorted(before - after):
        print("REMOVED", *item)
    if before - after:
        raise SystemExit("Review removed or changed signatures")
    print(
        "PASS preserved",
        len(before),
        "public declarations and members, added",
        len(after - before),
    )
