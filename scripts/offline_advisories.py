"""Compare Maven or npm OSV explicit version lists with local inventories."""

from pathlib import Path
import argparse
import hashlib
import json
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("database", type=Path)
parser.add_argument("--inventory", type=Path, action="append")
parser.add_argument("--sha256", help="Require a previously reviewed OSV archive digest")
parser.add_argument(
    "--npm",
    action="store_true",
    help="Check the npm lock inventory from private_audit.py",
)
args = parser.parse_args()
ecosystem = "npm" if args.npm else "Maven"
if (
    args.sha256
    and hashlib.sha256(args.database.read_bytes()).hexdigest() != args.sha256
):
    raise ValueError("Unexpected OSV database digest")
graphs = {}
for path in args.inventory or [Path("build/audit.json")]:
    if path in graphs:
        raise ValueError("Duplicate inventory")
    deps = set()
    inventory = json.loads(path.read_text())
    if args.npm:
        for location, version in inventory["npm"].items():
            parent, marker, name = location.rpartition("/node_modules/")
            if not parent or not marker or not name or not version:
                raise ValueError("Invalid npm entry")
            deps.add((name, version))
    else:
        for coordinate in inventory["declared_gradle"]:
            group, artifact, version = coordinate.split(":")
            if not group or not artifact or not version:
                raise ValueError("Invalid coordinate")
            if group != "io.github.balus13.cacheoncue":
                deps.add((group + ":" + artifact, version))
    if not deps:
        raise ValueError("No external coordinates")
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
            if package.get("ecosystem") != ecosystem:
                continue
            seen += 1
            for v in affected.get("versions", []):
                key = package["name"], v
                if key in deps:
                    issues.add((*key, advisory["id"]))
if seen == 0:
    raise ValueError(f"No {ecosystem} records")
for path, graph in graphs.items():
    matches = sorted(issue for issue in issues if issue[:2] in graph)
    print(
        path,
        f"Explicit {ecosystem} version matches",
        len(matches),
        "coordinates checked",
        len(graph),
    )
    for issue in matches:
        print(*issue)
if issues:
    raise SystemExit(1)
