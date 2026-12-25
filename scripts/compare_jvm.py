"""Compare public JVM declarations with a previously built checkout, including nested classes."""

import os
from pathlib import Path
import subprocess
import sys
import zipfile


COMMON = {
    "api",
    "core",
    "prediction",
    "cohorts",
    "adaptive",
    "scheduler",
    "storage",
    "cluster",
    "observability",
    "billing",
    "redis-lettuce",
    "java",
    "engine",
}


def members(root, common=False):
    version = (root / "VERSION").read_text().strip()
    jars = sorted(root.glob(f"framework/*/build/libs/*-{version}.jar"))
    if common:
        jars = [jar for jar in jars if jar.parents[2].name in COMMON]
        if {jar.parents[2].name for jar in jars} != COMMON:
            raise ValueError("Missing a shared 2.20.0 module")
    elif len(jars) != 15:
        raise ValueError("Build all fifteen module JARs in both checkouts")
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
