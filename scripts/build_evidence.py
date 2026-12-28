"""Create deterministic component inventories and unsigned rehearsal evidence."""

import hashlib
import json
import re
from pathlib import Path
from sys import argv
from sdk_preview import bom, component
from verify_candidate import MODULES, GROUP, ROOT, VERSION


def inventory(kind, version):
    if kind == "maven":
        for module in MODULES:
            name = "cacheoncue-" + module
            prefix = f"build/repository/{GROUP.replace('.', '/')}/{name}/{version}/{name}-{version}"
            for ext in (".jar", "-sources.jar", "-javadoc.jar", ".pom", ".module"):
                yield (
                    prefix + ext,
                    name,
                    f"pkg:maven/{GROUP}/{name}@{version}" if ext == ".jar" else None,
                )
    elif kind == "sdk":
        yield (
            f"build/python/cacheoncue-{version}-py3-none-any.whl",
            "cacheoncue",
            f"pkg:pypi/cacheoncue@{version}",
        )
        yield f"build/python/cacheoncue-{version}.tar.gz", "cacheoncue", None
        yield (
            f"typescript/build/cacheoncue-{version}.tgz",
            "cacheoncue",
            f"pkg:npm/cacheoncue@{version}",
        )
        yield (
            f"dotnet/bin/CacheOnCue.{version}.nupkg",
            "CacheOnCue",
            f"pkg:nuget/CacheOnCue@{version}",
        )
    else:
        raise ValueError("Unknown inventory")


def collect(root, kind, version, revision):
    if not re.fullmatch(r"[0-9a-f]{40}", revision) or not re.fullmatch(
        r"3\.\d+\.\d+", version
    ):
        raise ValueError("Expected a full Git object ID and stable version")
    lines = (root / f"build/{kind}.sha256").read_text().splitlines()
    hashes = {}
    for line in lines:
        digest, name = line.split("  ", 1)
        if name in hashes or not re.fullmatch("[0-9a-f]{64}", digest):
            raise ValueError("Invalid or duplicate digest")
        hashes[name] = digest
    expected = list(inventory(kind, version))
    if set(hashes) != {item[0] for item in expected}:
        raise ValueError("Unexpected release file set")
    packages = []
    for name, package, purl in expected:
        file = root / name
        if (
            file.resolve() != file
            or not file.is_file()
            or not file.stat().st_size
            or hashlib.sha256(file.read_bytes()).hexdigest() != hashes[name]
        ):
            raise ValueError(f"Mismatch: {name}")
        if purl:
            item = component(package, version, purl)
            item["hashes"] = [{"alg": "SHA-256", "content": hashes[name]}]
            packages.append(item)
    data = bom(packages)
    record = {
        "source": "https://github.com/balus13/CacheOnCue",
        "revision": revision,
        "version": version,
        "mode": "unsigned-local-rehearsal",
        "export": "scripts/package_mode.py --export release",
        "sha256": hashes,
        "component_inventory_sha256": hashlib.sha256(data).hexdigest(),
    }
    return data, (json.dumps(record, sort_keys=True, indent=2) + "\n").encode()


if __name__ == "__main__":
    _, kind, revision = argv
    data, record = collect(ROOT, kind, VERSION, revision)
    (ROOT / f"build/{kind}.cdx.json").write_bytes(data)
    (ROOT / f"build/{kind}.evidence.json").write_bytes(record)
    print(
        "PASS unsigned", kind, "evidence", revision, hashlib.sha256(record).hexdigest()
    )
