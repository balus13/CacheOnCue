"""Copy the local unsigned package with deterministic ZIP metadata."""

from pathlib import Path
from sys import argv
from xml.etree import ElementTree as ET
import re
from zipfile import ZipFile, ZipInfo

version = (Path(__file__).resolve().parents[1] / "VERSION").read_text().strip()
name = f"CacheOnCue.{version}.nupkg"
expected = {
    "_rels/.rels",
    "CacheOnCue.nuspec",
    "LICENSE",
    "NOTICE",
    "README.md",
    "lib/net10.0/CacheOnCue.dll",
    "[Content_Types].xml",
    "package/services/metadata/core-properties/nuget.psmdcp",
}
source = Path(argv[1])
target = Path(argv[2])
if source.name != name or target.name != name:
    raise SystemExit("Unexpected package name")
with ZipFile(source) as z:
    if set(z.namelist()) != expected or len(z.namelist()) != len(expected):
        raise SystemExit("Unexpected or signed package")
    data = {n: z.read(n) for n in expected}
revision = argv[3]
metadata = ET.fromstring(data["CacheOnCue.nuspec"]).findall(".//{*}repository")
if (
    not re.fullmatch("[0-9a-f]{40}", revision)
    or len(metadata) != 1
    or metadata[0].get("commit") != revision
    or metadata[0].get("type") != "git"
    or metadata[0].get("url") != "https://github.com/balus13/CacheOnCue"
):
    raise SystemExit("Unexpected source revision or repository")
target.parent.mkdir(exist_ok=True, parents=True)
with ZipFile(target, "x") as z:
    for n in sorted(data):
        info = ZipInfo(n)
        info.create_system = 3
        info.external_attr = 0o100644 << 16
        z.writestr(info, data[n])
with ZipFile(target) as z:
    if {n: z.read(n) for n in z.namelist()} != data:
        raise SystemExit("Changed payload")
