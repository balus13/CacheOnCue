"""Check distribution metadata, licensed archives and relative documentation links."""

from pathlib import Path
import re, zipfile, hashlib, json

root = Path(__file__).resolve().parents[1]


def require(test, message):
    if not test:
        raise SystemExit(str(message))


for f in [
    "NOTICE",
    "LICENSE",
    "AUTHORS.md",
    "CITATION.cff",
    "SECURITY.md",
    "README.md",
    "CONTRIBUTING.md",
]:
    require((root / f).is_file(), f)
require("Apache-2.0" in (root / "CITATION.cff").read_text(), "Citation license")
for md in root.rglob("*.md"):
    if set(md.parts) & {".tools", ".servers", "build", ".git", "node_modules"}:
        continue
    for ref in re.findall(r"\]\(([^)]+)\)", md.read_text()):
        if ref.startswith(("https://", "http://", "#")):
            continue
        path = (md.parent / ref.split("#")[0]).resolve()
        require(path.is_relative_to(root) and path.is_file(), (md, ref))
for item in json.loads((root / "docs/dependencies.json").read_text()):
    artifact = item["artifact"] + "-" + item["version"] + ".jar"
    known = (root / "checksums").read_text() + (root / "integration/pins").read_text()
    require(item["sha256"] + "  " + artifact in known, artifact)
for module in ("core", "local", "testkit", "tests", "sample", "integration", "visit"):
    jar = root / "build" / (module + ".jar")
    with zipfile.ZipFile(jar) as z:
        require(z.testzip() is None, jar)
        for n in ("LICENSE", "NOTICE"):
            require(z.read("META-INF/" + n) == (root / n).read_bytes(), (jar, n))
        require(not any("example/demandcache/" in name for name in z.namelist()), jar)
for line in (root / "research/freeze.sha256").read_text().splitlines():
    expected, name = line.split()
    require(
        hashlib.sha256((root / "research" / name).read_bytes()).hexdigest() == expected,
        name,
    )
print("PASS seven JARs, metadata, documentation links, dependencies and study hashes")
