"""Offline distribution audit. Never print matched content or Git addresses."""

from pathlib import Path
import hashlib
import json
import re
import subprocess
import sys
import tomllib
import xml.etree.ElementTree as ET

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
addresses = git("log", "HEAD", "--format=%ae%n%ce").lower().splitlines()
outside = [a for a in addresses if not a.endswith(b"@users.noreply.github.com")]
shallow = git("rev-parse", "--is-shallow-repository").strip() != b"false"
print(
    "PRIVACY non-noreply fields",
    len(outside),
    "of",
    len(addresses),
    "distinct",
    len(set(outside)),
    "shallow",
    shallow,
)
if "--public-check" in sys.argv:
    require(not shallow and not outside, "Hold public distribution for history review")
    # The compatibility demo may override transitive versions. Consumers still
    # receive the starter's declared dependencies, so check those independently.
    from spring_review import require_fixes

    boot3 = {
        c.rsplit(":", 1)[1]
        for c in coordinates
        if c.startswith("org.springframework.boot:spring-boot-starter-") and ":3." in c
    }
    require(
        len(boot3) == 1, "Review missing or inconsistent Boot 3 starter declarations"
    )
    inventory = root / "build/resolved.json"
    require(inventory.is_file(), "Run inventoryResolved before the distribution review")
    graph = json.loads(inventory.read_text())["declared_gradle"]
    versions = {
        row.split(":")[2]
        for row in graph
        if row.startswith("org.springframework.boot:spring-boot:3.")
    }
    require(boot3 == versions, "Boot 3 declarations and resolved versions differ")
    for line in ("3", "4"):
        groups = {
            "org.springframework.boot": line,
            "org.springframework": str(int(line) + 3),
        }
        names = [
            f"{artifact}-{version}.jar"
            for row in graph
            for group, artifact, version in [row.split(":")]
            if group in groups and version.startswith(groups[group] + ".")
        ]
        try:
            require_fixes(names, line)
        except ValueError as error:
            raise SystemExit(f"Hold public distribution: {error}") from error
