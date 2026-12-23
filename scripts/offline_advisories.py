"""Compare public Maven OSV explicit version lists with local Gradle inventory."""
from pathlib import Path
import argparse
import json
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("database", type=Path)
parser.add_argument("--inventory", type=Path, default=Path("build/audit.json"))
args = parser.parse_args()
deps = set()
for coordinate in json.loads(args.inventory.read_text())["declared_gradle"]:
    name, version = coordinate.rsplit(":", 1)
    if not name.startswith("io.github.balus13.cacheoncue:"):
        deps.add((name, version))
if not deps:
    raise ValueError("No external Maven coordinates")
issues = set()
seen = 0
with zipfile.ZipFile(args.database) as database:
    for item in database.infolist():
        if not item.filename.endswith(".json"):
            continue
        advisory = json.loads(database.read(item))
        if advisory.get("withdrawn"):
            continue
        for affected in advisory.get("affected", []):
            package = affected.get("package", {})
            if package.get("ecosystem") != "Maven":
                continue
            seen += 1
            for v in affected.get("versions", []):
                key = package["name"], v
                if key in deps:
                    issues.add((*key, advisory["id"]))
if seen == 0:
    raise ValueError("No Maven records")
print("Explicit Maven version matches", len(issues), "coordinates checked", len(deps))
for issue in sorted(issues):
    print(*issue)
if issues:
    raise SystemExit(1)
