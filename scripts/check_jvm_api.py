"""Pin public top-level JVM declarations per module. Run after building the JARs."""

from pathlib import Path
import hashlib
import os
import subprocess
import sys
import zipfile
from verify_candidate import BOOT4_ONLY, MODULES

root = Path(__file__).resolve().parents[1]
javap = (
    str(Path(os.environ["JAVA_HOME"]) / "bin/javap")
    if os.getenv("JAVA_HOME")
    else "javap"
)


def snapshot(project):
    version = (project / "VERSION").read_text().strip()
    jars = sorted(project.glob(f"framework/*/build/libs/*-{version}.jar"))
    if BOOT4_ONLY:
        jars = [jar for jar in jars if jar.parents[2].name != "spring-boot-starter"]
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
        if BOOT4_ONLY:
            expected = [
                line for line in expected if not line.startswith("spring-boot-starter ")
            ]
        actual = sorted(snapshot(root))
        if expected != actual:
            raise SystemExit(
                "Review public JVM changes before updating the baseline\n"
                + "\n".join(sorted(set(expected) ^ set(actual)))
            )
        print(
            f"PASS {len(actual)} top-level public JVM declarations across {len(MODULES)} modules"
        )
