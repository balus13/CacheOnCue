"""Check a resolved JAR directory or executable Boot JAR without launching the host."""

import argparse
from pathlib import Path
import re
from zipfile import ZipFile
from spring_review import require_fixes


def check(names, line):
    starters = [n for n in names if re.match(r"cacheoncue-spring-boot4?-starter-", n)]
    if line != "4":
        raise ValueError("Only Spring Boot 4 is supported")
    expected = "spring-boot4-starter"
    if len(starters) != 1 or not starters[0].startswith(f"cacheoncue-{expected}-"):
        raise ValueError(f"Expected only cacheoncue-{expected}, found {starters}")
    for module, major in (
        ("spring-boot", line),
        ("spring-boot-autoconfigure", line),
        ("spring-core", str(int(line) + 3)),
        ("spring-web", str(int(line) + 3)),
        ("spring-webmvc", str(int(line) + 3)),
    ):
        matches = [n for n in names if re.match(module + r"-[0-9]", n)]
        if len(matches) != 1 or not matches[0].startswith(f"{module}-{major}."):
            raise ValueError(f"Expected one {module} {major}.x, found {matches}")


def inspect(path, line, strict=False):
    if path.is_dir():
        names = [f.name for f in path.glob("*.jar") if f.is_file()]
    else:
        with ZipFile(path) as archive:
            names = [
                Path(n).name
                for n in archive.namelist()
                if n.startswith("BOOT-INF/lib/") and n.endswith(".jar")
            ]
    check(names, line)
    if strict:
        require_fixes(names, line)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("line", choices=["4"])
    parser.add_argument("path", type=Path)
    parser.add_argument("--require-fixes", action="store_true")
    args = parser.parse_args()
    try:
        inspect(args.path, args.line, args.require_fixes)
    except ValueError as error:
        parser.error(str(error))
    print("PASS single starter and matching Spring major versions")
