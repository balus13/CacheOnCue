"""Validate the local Central candidate without contacting any registry."""

from pathlib import Path
import hashlib
from xml.etree import ElementTree as ET
from zipfile import ZipFile
from verify_candidate import GROUP, MODULES, VERSION, ROOT, check_pom


def check_documentation(path):
    with ZipFile(path) as jar:
        names = jar.namelist()
        if jar.testzip() or len(names) != len(set(names)):
            raise ValueError(f"Corrupt documentation in {path.name}")
        if "index.html" not in names or b"<html" not in jar.read("index.html").lower():
            raise ValueError(f"Missing API index in {path.name}")
        if not any(
            n.endswith(".html") and "/" in n and n != "META-INF/index.html"
            for n in names
        ):
            raise ValueError(f"Missing API pages in {path.name}")
        for name in ("LICENSE", "NOTICE"):
            if jar.read("META-INF/" + name) != (ROOT / name).read_bytes():
                raise ValueError(f"Missing attribution in {path.name}")


def artifacts():
    root = ROOT / "build/repository" / GROUP.replace(".", "/")
    for module in MODULES:
        name = "cacheoncue-" + module
        directory = root / name / VERSION
        for ext in (".pom", ".jar", "-sources.jar", "-javadoc.jar", ".module"):
            path = directory / (name + "-" + VERSION + ext)
            if not path.is_file() or path.is_symlink() or not path.stat().st_size:
                raise ValueError(f"Missing local file {path}")
            if ext == ".pom":
                pom = ET.parse(path).getroot()
                check_pom(pom, name)
                if [
                    pom.findtext("{*}" + k)
                    for k in ("groupId", "artifactId", "version")
                ] != [GROUP, name, VERSION]:
                    raise ValueError(f"Wrong coordinates in {path.name}")
            elif ext == "-javadoc.jar":
                check_documentation(path)
            elif ext.endswith(".jar"):
                with ZipFile(path) as jar:
                    if jar.testzip() or not any(
                        n.endswith(
                            (".java", ".kt") if ext == "-sources.jar" else ".class"
                        )
                        for n in jar.namelist()
                    ):
                        raise ValueError(f"Missing classes or sources in {path.name}")
            data = path.read_bytes()
            for algorithm in ("md5", "sha1", "sha256", "sha512"):
                expected = hashlib.new(
                    algorithm, data, usedforsecurity=False
                ).hexdigest()
                if Path(str(path) + "." + algorithm).read_text().strip() != expected:
                    raise ValueError(f"Checksum mismatch for {path.name} ({algorithm})")
            yield path


if __name__ == "__main__":
    files = list(artifacts())
    print(
        f"PASS {len(MODULES)} modules, {len(files)} unsigned artifacts and {4 * len(files)} local checksums"
    )
