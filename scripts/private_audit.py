"""Local distribution audit. Never print matched content or Git addresses."""

import argparse
import hashlib
import json
import re
import subprocess
import tomllib
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

from release_policy import review_history

parser = argparse.ArgumentParser(description=__doc__)
mode = parser.add_mutually_exclusive_group()
mode.add_argument(
    "--public-check", action="store_true", help="Review the Boot 4 graph and history"
)
mode.add_argument(
    "--sdk-check", action="store_true", help="Verify only the Boot 4 SDK ZIP"
)
parser.add_argument(
    "--github-merges",
    action="store_true",
    help="Check additional public merge IDs against the GitHub API",
)
args = parser.parse_args()

root = Path(__file__).resolve().parents[1]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=root)


def require(condition, message):
    if not condition:
        raise SystemExit(message)


files = git("ls-files", "-z").decode().strip("\0").split("\0")
signatures = re.compile(
    rb"-----BEGIN (?:RSA |OPENSSH |EC |DSA )?PRIVATE KEY-----|gh[pousr]_[a-zA-Z0-9]{36,}|AKIA[A-Z0-9]{16}"
)
# Only reviewed, byte-identical publisher jobs may obtain write permissions.
PUBLISHERS = {
    ".github/workflows/ghcr.yml": "76fdbf053c5b23f871b4acb5a4b2efe4032aee82cb4942d557d0a71d29c3d81a",
    ".github/workflows/pages.yml": "dd163e4e39ff9c06bb6399532d755acb303a277828dc0c8c1ff17501e102a83b",
    ".github/workflows/publish-npm.yml": "4e4d3ac5fc49adf574b3fa83e022143347f65228092ff3cb7fd99b486f87a301",
    ".github/workflows/publish-pypi.yml": "848a36b595bf13da65e420fa4493fba651fe7ecb2b784b4ce0c7487e3e33971e",
    ".github/workflows/publish-nuget.yml": "3a958023257d3f65201276ef4a09eaf6d1ff9de69743e7efbb680409ffbc8581",
}
require(PUBLISHERS.keys() <= set(files), "Missing reviewed publisher")
for name in files:
    path = root / name
    require(not path.is_symlink(), "Unexpected symlink")
    require(
        path.name not in {".env", ".npmrc", ".pypirc", "id_rsa"}
        and path.suffix.lower() not in {".key", ".p12", ".jks", ".jfr", ".pem"},
        "Private file type",
    )
    require(
        not signatures.search(path.read_bytes()), "Review credential pattern in " + name
    )
    if name.startswith(".github/workflows/"):
        workflow = path.read_text()
        if name in PUBLISHERS:
            require(
                hashlib.sha256(path.read_bytes()).hexdigest() == PUBLISHERS[name],
                "Re-review publishing workflow " + name,
            )
            if name == ".github/workflows/ghcr.yml":
                workflow = workflow.replace("      packages: write\n", "", 1)
            else:
                workflow = workflow.replace("      id-token: write\n", "", 1)
            if name == ".github/workflows/pages.yml":
                workflow = workflow.replace("      pages: write\n", "", 1)
        require(
            "permissions:\n  contents: read" in workflow
            and not re.search(r"(?m)^\s*[\w-]+:\s*write(?:-all)?\s*$", workflow),
            "Review workflow permissions in " + name,
        )
        require(
            "persist-credentials: false" in workflow
            and "pull_request_target" not in workflow,
            "Review checkout trust boundary in " + name,
        )
        for action in re.findall(r"(?m)^\s*-?\s*uses:\s*(\S+)", path.read_text()):
            require(
                re.fullmatch(r"[^@]+@[0-9a-f]{40}", action),
                "Unpinned action in " + name,
            )

require(
    hashlib.sha256(
        (root / "gradle/wrapper/gradle-wrapper.jar").read_bytes()
    ).hexdigest()
    == "2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046",
    "Gradle wrapper",
)
wrapper = (root / "gradle/wrapper/gradle-wrapper.properties").read_text().splitlines()
require(
    "distributionSha256Sum=8d97a97984f6cbd2b85fe4c60a743440a347544bf18818048e611f5288d46c94"
    in wrapper
    and "validateDistributionUrl=true" in wrapper,
    "Gradle distribution pin",
)
sdk = ET.parse(root / "dotnet/CacheOnCue/CacheOnCue.csproj")
require(not sdk.findall(".//PackageReference"), "Review new NuGet dependencies")
inventory = {}
for folder in ("typescript", "examples/nestjs"):
    lock = json.loads((root / folder / "package-lock.json").read_text())
    for name, entry in lock["packages"].items():
        if not name:
            continue
        if folder == "examples/nestjs" and name == "node_modules/cacheoncue":
            require(entry["resolved"] == "file:../../typescript", "Local SDK link")
            continue
        require(
            entry["resolved"].startswith("https://registry.npmjs.org/")
            and entry["integrity"].startswith("sha512-"),
            "Review npm dependency " + name,
        )
        inventory[folder + "/" + name] = entry["version"]

project = tomllib.loads((root / "python/pyproject.toml").read_text())["project"]
require(not project.get("dependencies"), "Review new Python runtime dependencies")
require(
    not re.search(r"(?m)^\s*(?:require|replace)\b", (root / "go/go.mod").read_text()),
    "Review Go dependencies",
)
coordinates = set()
for name in files:
    if name.endswith(".gradle"):
        coordinates.update(
            re.findall(
                r"""['"]([\w.-]+:[\w.-]+:[\w.+-]+)['"]""", (root / name).read_text()
            )
        )
require(
    all("+" not in c and "SNAPSHOT" not in c for c in coordinates),
    "Dynamic JVM dependency",
)
output = root / "build/audit.json"
output.parent.mkdir(exist_ok=True)
output.write_text(
    json.dumps(
        {
            "npm": inventory,
            "declared_gradle": sorted(coordinates),
            "python_extras": project.get("optional-dependencies", {}),
        },
        indent=2,
        sort_keys=True,
    )
)
print(
    "AUDIT tracked",
    len(files),
    "locked npm entries",
    len(inventory),
    "literal Gradle coordinates",
    len(coordinates),
)


def read_public(path):
    endpoint = "https://api.github.com/repos/balus13/CacheOnCue/" + path
    with urllib.request.urlopen(endpoint, timeout=30) as response:
        require(response.url == endpoint, "Unexpected GitHub redirect")
        return json.load(response)


history = git("--no-replace-objects", "log", "HEAD", "--format=%H%x00%P%x00%ae%x00%ce")
total, reviewed, rejected = review_history(
    history.decode().splitlines(), read_public if args.github_merges else None
)
shallow = git("rev-parse", "--is-shallow-repository").strip() != b"false"
print(
    "PRIVACY commits",
    total,
    "reviewed merges",
    reviewed,
    "unexpected fields",
    rejected,
    "shallow",
    shallow,
)
if args.public_check or args.sdk_check or args.github_merges:
    require(not shallow and not rejected, "Hold public distribution for history review")
if args.sdk_check:
    from sdk_preview import verify_preview

    verify_preview()
    print("PASS SDK ZIP only, full source and other artifacts excluded")
if args.public_check:
    from release_policy import check_sdk_graph

    inventory = root / "build/resolved.json"
    require(inventory.is_file(), "Run inventoryResolved before the distribution review")
    graph = json.loads(inventory.read_text())["declared_gradle"]
    starters = {
        c
        for c in coordinates
        if c.startswith("org.springframework.boot:spring-boot-starter-")
    }
    require(
        starters
        == {
            "org.springframework.boot:spring-boot-starter-" + suffix + ":4.0.10"
            for suffix in ("jdbc", "actuator", "webmvc")
        },
        "Review Boot declarations",
    )
    require(starters <= set(graph), "Starter declarations differ from resolved graph")
    check_sdk_graph(graph)
