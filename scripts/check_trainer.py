"""Offline PyPI OSV check for exact pinned training versions. Exit nonzero on matches."""

import argparse
import hashlib
import json
from pathlib import Path
import zipfile
from packaging.requirements import Requirement
from packaging.utils import canonicalize_name
from packaging.version import Version


def includes(version, affected):
    if str(version) in affected.get("versions", []):
        return True
    for interval in affected.get("ranges", []):
        if interval["type"] != "ECOSYSTEM":
            continue
        active = False
        for event in interval["events"]:
            kind, bound = next(iter(event.items()))
            if kind == "introduced":
                active = bound == "0" or version >= Version(bound)
            elif kind in ("fixed", "limit", "last_affected"):
                if active and (
                    version < Version(bound)
                    or (kind == "last_affected" and version == Version(bound))
                ):
                    return True
                active = False
            else:
                raise ValueError(kind)
        if active:
            return True
    return False


def check(path, digest):
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        raise ValueError("Unexpected OSV archive digest")
    root = Path(__file__).resolve().parents[1]
    lock = root / "optional-ai/training/linux-py312-lock.txt"
    packages = {}
    for line in lock.read_text().splitlines():
        req = Requirement(line)
        (pin,) = req.specifier
        name = canonicalize_name(req.name)
        if pin.operator != "==" or name in packages:
            raise ValueError(line)
        packages[name] = Version(pin.version)
    matches = set()
    records = 0
    with zipfile.ZipFile(path) as db:
        for item in db.infolist():
            if not item.filename.endswith(".json"):
                continue
            advisory = json.loads(db.read(item))
            if advisory.get("withdrawn"):
                continue
            for a in advisory.get("affected", []):
                pkg = a.get("package", {})
                if pkg.get("ecosystem") != "PyPI":
                    continue
                records += 1
                name = canonicalize_name(pkg["name"])
                if name in packages and includes(packages[name], a):
                    matches.add((name, str(packages[name]), advisory["id"]))
    if not packages or not records:
        raise ValueError("Missing inventory or PyPI records")
    print("Pins", len(packages), "active PyPI entries", records)
    for result in sorted(matches):
        print("REVIEW", *result)
    return bool(matches)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("database", type=Path)
    parser.add_argument("--sha256", required=True)
    args = parser.parse_args()
    raise SystemExit(int(check(args.database, args.sha256)))
