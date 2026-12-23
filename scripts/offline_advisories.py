"""Compare public Maven OSV explicit version lists with local Gradle inventory."""
from pathlib import Path
import argparse
import hashlib
import json
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("database", type=Path)
parser.add_argument("--inventory", type=Path, action="append")
parser.add_argument("--sha256", help="Require a previously reviewed OSV archive digest")
args = parser.parse_args()
if args.sha256 and hashlib.sha256(args.database.read_bytes()).hexdigest() != args.sha256:
    raise ValueError("Unexpected Maven database digest")
graphs = {}
for path in args.inventory or [Path("build/audit.json")]:
    if path in graphs:
        raise ValueError("Duplicate inventory")
    deps = set()
    for coordinate in json.loads(path.read_text())["declared_gradle"]:
        group, artifact, version = coordinate.split(":")
        if not group or not artifact or not version:
            raise ValueError("Invalid coordinate")
        if group != "io.github.balus13.cacheoncue":
            deps.add((group + ":" + artifact, version))
    if not deps:
        raise ValueError("No external Maven coordinates")
    graphs[path] = deps
deps = set.union(*graphs.values())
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
for path, graph in graphs.items():
    matches = sorted(issue for issue in issues if issue[:2] in graph)
    print(path, "Explicit Maven version matches", len(matches), "coordinates checked", len(graph))
    for issue in matches:
        print(*issue)
if issues:
    raise SystemExit(1)
