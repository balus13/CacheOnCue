"""Assemble a local, checksum-verified kit. No registry or upload client."""

from pathlib import Path
from hashlib import sha256
from zipfile import ZipFile, ZIP_DEFLATED
import json
import os
import tempfile
import package_source
from verify_private_kit import expected_names

root = Path(__file__).resolve().parents[1]
build = root / "build"
version = (root / "VERSION").read_text().strip()
entries = {}


def add(path, target, digest=None):
    if not path.resolve().is_relative_to(root) or target in entries:
        raise ValueError(target)
    actual = sha256(path.read_bytes()).hexdigest()
    if digest is not None and actual != digest:
        raise ValueError(f"Checksum changed for {target}")
    entries[target] = (path, actual)


# A version label alone cannot distinguish changes within the same RC.

with tempfile.TemporaryDirectory() as folder:
    package_source.main(Path(folder))
    name = f"CacheOnCue-{version}-source.zip"
    if (Path(folder) / name).read_bytes() != (build / name).read_bytes():
        raise SystemExit("Source ZIP is stale. Repeat the clean candidate build.")

for line in (build / "private-packages.sha256").read_text().splitlines():
    digest, name = line.split("  ", 1)
    add(root / name, "packages/" + Path(name).name, digest)
if len(entries) != 4:
    raise ValueError("Missing SDK package or source ZIP")
for line in (build / "candidate.sha256").read_text().splitlines():
    digest, name = line.split("  ", 1)
    if name.endswith(".zip"):
        if entries["packages/" + name][1] != digest:
            raise ValueError("Source archive mismatch")
        continue
    matches = list((build / "repository").glob("**/" + name))
    if len(matches) != 1 or matches[0].parent.name != version:
        raise ValueError(name)
    add(matches[0], matches[0].relative_to(build).as_posix(), digest)

for name in ("LICENSE", "NOTICE", "SECURITY.md", "site/index.html", "build/audit.json"):
    add(root / name, name)
if set(entries) != expected_names():
    raise ValueError("Unexpected package or Maven module inventory")
manifest = {
    "version": version,
    "private": True,
    "sha256": {k: v[1] for k, v in entries.items()},
}
target = build / f"CacheOnCue-{version}-private.zip"
with tempfile.TemporaryDirectory(dir=build) as tmp:
    file = Path(tmp) / target.name
    with ZipFile(file, "w", ZIP_DEFLATED) as out:
        for name, (path, _) in sorted(entries.items()):
            out.write(path, name)
        out.writestr("manifest.json", json.dumps(manifest, indent=2, sort_keys=True))
    with ZipFile(file) as archive:
        if archive.testzip() or any(
            sha256(archive.read(k)).hexdigest() != v
            for k, v in manifest["sha256"].items()
        ):
            raise ValueError("Private kit verification failed")
    os.replace(file, target)
print("PRIVATE_KIT", target.name, len(entries), sha256(target.read_bytes()).hexdigest())
