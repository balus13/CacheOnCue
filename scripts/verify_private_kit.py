"""Check a private kit against the trusted build log, without extraction."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
from zipfile import ZipFile

from verify_candidate import GROUP, MODULES, VERSION


def expected_names():
    wheel = VERSION.replace("-RC", "rc")
    names = {
        "LICENSE",
        "NOTICE",
        "SECURITY.md",
        "build/audit.json",
        "site/index.html",
        f"packages/CacheOnCue-{VERSION}-source.zip",
        f"packages/CacheOnCue.{VERSION}.nupkg",
        f"packages/cacheoncue-{wheel}-py3-none-any.whl",
        f"packages/cacheoncue-{VERSION}.tgz",
    }
    for module in MODULES:
        name = "cacheoncue-" + module
        prefix = (
            f"repository/{GROUP.replace('.', '/')}/{name}/{VERSION}/{name}-{VERSION}"
        )
        names.update(
            prefix + suffix for suffix in (".jar", "-sources.jar", ".module", ".pom")
        )
    return names


def unique(pairs):
    if len(dict(pairs)) != len(pairs):
        raise ValueError("Duplicate manifest key")
    return dict(pairs)


def digest(stream):
    result = sha256()
    for block in iter(lambda: stream.read(1024 * 1024), b""):
        result.update(block)
    return result.hexdigest()


def verify(path, trusted):
    names = expected_names()
    with path.open("rb") as stream:
        if digest(stream) != trusted:
            raise ValueError("Kit differs from the trusted build digest")
        stream.seek(0)
        with ZipFile(stream) as archive:
            entries = archive.namelist()
            if len(entries) != len(names) + 1 or set(entries) != names | {
                "manifest.json"
            }:
                raise ValueError("Unexpected kit inventory")
            manifest = json.loads(
                archive.read("manifest.json"), object_pairs_hook=unique
            )
            if manifest["version"] != VERSION or manifest["private"] is not True:
                raise ValueError("Wrong version or visibility")
            if set(manifest["sha256"]) != names:
                raise ValueError("Incomplete manifest")
            for name in sorted(names):
                with archive.open(name) as payload:
                    if digest(payload) != manifest["sha256"][name]:
                        raise ValueError(f"Payload mismatch in {name}")
    return len(names)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("kit", type=Path)
    parser.add_argument(
        "trusted_sha256", help="Whole-file digest from the trusted PRIVATE_KIT log"
    )
    args = parser.parse_args()
    print(
        "PASS private kit", VERSION, verify(args.kit, args.trusted_sha256), "payloads"
    )
