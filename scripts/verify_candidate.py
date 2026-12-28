"""Rebuild the private release candidate from its own packaged source."""

import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
GROUP = "io.github.balus13.cacheoncue"
VERSION = (ROOT / "VERSION").read_text().strip()
PREFIX = f"CacheOnCue-{VERSION}"
MODULES = (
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
    "spring-boot4-starter",
    "redis-lettuce",
    "java",
    "engine",
)


def run(cwd, *args):
    subprocess.run(args, cwd=cwd, check=True)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def check_pom(pom, name):
    repo = "https://github.com/balus13/CacheOnCue"
    fields = {
        "name": name,
        "url": repo,
        "developers/developer/id": "balus13",
        "developers/developer/name": "Valentin Telegin",
        "developers/developer/email": "3013899+balus13@users.noreply.github.com",
        "scm/url": repo,
        "scm/connection": f"scm:git:{repo}.git",
        "scm/developerConnection": "scm:git:ssh://git@github.com/balus13/CacheOnCue.git",
        "licenses/license/name": "Apache License, Version 2.0",
        "licenses/license/url": "https://www.apache.org/licenses/LICENSE-2.0.txt",
    }
    for path, value in fields.items():
        items = pom.findall("{*}" + path.replace("/", "/{*}"))
        if len(items) != 1 or items[0].text != value:
            raise ValueError(f"Review {path} in {name}")
    if not (pom.findtext("{*}description") or "").strip():
        raise ValueError(f"Missing description in {name}")


def artifacts(root):
    result = {}
    for module in MODULES:
        name = "cacheoncue-" + module
        repo = root / "build/repository" / GROUP.replace(".", "/") / name / VERSION
        base = f"{name}-{VERSION}"
        pom = ET.parse(repo / (base + ".pom")).getroot()
        check_pom(pom, name)
        coordinates = [
            pom.findtext("{*}" + field)
            for field in ("groupId", "artifactId", "version")
        ]
        if coordinates != [GROUP, name, VERSION]:
            raise ValueError(f"Unexpected coordinates for {name}")
        for dep in pom.findall("./{*}dependencies/{*}dependency"):
            if dep.findtext("{*}groupId") == GROUP and (
                dep.findtext("{*}version") != VERSION
                or dep.findtext("{*}artifactId")
                not in {"cacheoncue-" + m for m in MODULES}
            ):
                raise ValueError(f"Inconsistent internal dependency for {name}")
        for suffix in (".jar", "-sources.jar", ".pom", ".module"):
            path = repo / (base + suffix)
            result[path.name] = digest(path)
            if suffix.endswith(".jar"):
                with ZipFile(path) as jar:
                    if jar.testzip() is not None:
                        raise ValueError(f"Corrupt archive {path.name}")
                    for doc in ("LICENSE", "NOTICE"):
                        if jar.read("META-INF/" + doc) != (root / doc).read_bytes():
                            raise ValueError(f"Incorrect {doc} in {path.name}")
    return result


def main():
    expected = artifacts(ROOT)
    archive = ROOT / "build" / (PREFIX + "-source.zip")
    with tempfile.TemporaryDirectory(prefix="cacheoncue-rc-") as temp:
        copy = Path(temp) / "checkout"
        run(
            ROOT,
            "git",
            "clone",
            "--quiet",
            "--no-local",
            "--no-checkout",
            str(ROOT),
            str(copy),
        )
        head = subprocess.check_output(
            ["git", "rev-parse", "HEAD"], cwd=ROOT, text=True
        ).strip()
        run(copy, "git", "checkout", "--quiet", "--detach", head)
        run(copy, sys.executable, "scripts/package_source.py")
        other = copy / "build" / archive.name
        if digest(other) != digest(archive):
            raise ValueError("Independent source archives differ")
        with ZipFile(other) as source:
            source.extractall(temp)
        clean = Path(temp) / PREFIX
        gradle = ("bash", "gradlew", "--offline", "--no-build-cache", "--rerun-tasks")
        run(clean, *gradle, "publish")
        actual = artifacts(clean)
        if expected != actual:
            raise ValueError(
                [key for key in expected if expected[key] != actual.get(key)]
            )
        run(clean, sys.executable, "scripts/check_jvm_api.py")
        run(clean, *gradle, "-p", "examples/consumer", "clean", "run")
        run(clean, *gradle, "-p", "examples/java", "clean", "run", "conformance")
        run(clean, sys.executable, "conformance/reference.py")
    manifest = ROOT / "build/candidate.sha256"
    expected[archive.name] = digest(archive)
    manifest.write_text("".join(f"{v}  {k}\n" for k, v in sorted(expected.items())))
    print(
        f"PASS {len(expected)} byte-identical files including the source ZIP and {len(MODULES)} module sets"
    )


if __name__ == "__main__":
    main()
