"""Pin public top-level JVM declarations per module. Run after building the JARs."""

from pathlib import Path
import hashlib
import json
from compare_jvm import members
import os
import subprocess
import sys
import zipfile
from verify_candidate import MODULES

root = Path(__file__).resolve().parents[1]
javap = (
    str(Path(os.environ["JAVA_HOME"]) / "bin/javap")
    if os.getenv("JAVA_HOME")
    else "javap"
)


def snapshot(project):
    version = (project / "VERSION").read_text().strip()
    jars = sorted(project.glob(f"framework/*/build/libs/*-{version}.jar"))
    if sorted(jar.parents[2].name for jar in jars) != sorted(MODULES):
        raise ValueError("Unexpected JVM module inventory")
    for jar in jars:
        with zipfile.ZipFile(jar) as archive:
            classes = sorted(
                p[:-6].replace("/", ".")
                for p in archive.namelist()
                if p.endswith(".class") and "$" not in p
            )
        output = subprocess.check_output(
            [javap, "-classpath", str(jar), "-public", *classes], text=True
        )
        public = False
        for line in output.splitlines():
            if line.endswith("{"):
                public = line.startswith("public ")
                name = (
                    line.split("{")[0]
                    .split("<")[0]
                    .split(" extends ")[0]
                    .split(" implements ")[0]
                    .split()[-1]
                )
                lines = [line]
            elif public and line == "}":
                digest = hashlib.sha256("\n".join(sorted(lines)).encode()).hexdigest()
                yield f"{jar.parents[2].name} {name} {digest}"
                public = False
            elif public:
                lines.append(line.strip())


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--snapshot":
        print(*sorted(snapshot(Path(sys.argv[2]))), sep="\n")
    else:
        expected = (root / "verification/jvm-api.txt").read_text().splitlines()
        actual = sorted(snapshot(root))
        if expected != actual:
            raise SystemExit(
                "Review public JVM changes before updating the baseline\n"
                + "\n".join(sorted(set(expected) ^ set(actual)))
            )
        print(
            f"PASS {len(actual)} top-level public JVM declarations across {len(MODULES)} modules"
        )

        entries = members(root)
        expected = json.loads((root / "verification/jvm-members.json").read_text())
        if set(expected) != set(MODULES):
            raise SystemExit("Incomplete nested JVM inventory")
        for module in MODULES:
            rows = sorted(
                owner + " " + line for name, owner, line in entries if name == module
            )
            fingerprint = hashlib.sha256("\n".join(rows).encode()).hexdigest()
            if not rows or expected[module] != {
                "entries": len(rows),
                "sha256": fingerprint,
            }:
                raise SystemExit(
                    f"Review JVM members in {module} with scripts/compare_jvm.py"
                )
        print(f"PASS {len(entries)} JVM entries including nested classes")
