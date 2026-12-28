"""Distribution checks shared by the RC92 audit and the Boot 4 SDK preview."""

import re
from spring_review import require_fixes

# Reviewed after the privacy rewrite. Do not extend by author name or subject.
MERGES = frozenset(
    {
        "0427c8876e0be252fca43ebc0e1b5c90789db86e",
        "05d508180b7fe3ac0bba8ff49765c9c2c6a50034",
        "237a5df5f43cdfe16d34fc905522d7f853dd0506",
        "2af5aacbbf0112340922fa9ebc1e1292e142b743",
        "424fd91c045cfb243845e5444fbf4173d721820b",
        "54a846897af587c7415a2637bd07ce239ba3003c",
        "588d7cf2ac2ea511a25a8bc16f1c4151d71836e1",
        "5dc810e6b563a57f160b7bd4abab7bea7aa93771",
        "7a95bda322757a7817db4165e9677a63138caec6",
        "7b5a887543317562e71c7c1dd9db80c8dc21051c",
        "7c3c892a2f5128e73c484dd08f6cc0d03dddff15",
        "839e1b015a5ea63f56873f6d7e12177590ce4f53",
        "8c9c1a59bd60515c4757320e399b74f6475e2c6e",
        "9d6eaee590bfce582891e446f3ec0a1cd985006c",
        "9fbeac70abb4dbabed0e2e5ad5e88632168c97e6",
        "a111fb4f122bbe087485e367134727eac97041ad",
        "cbac9163b512095238f341bd2a59ff74f1c8147b",
        "d60a145c6c6ddd19f6f5809e6cb22d1ea8b2a58d",
        "d619124da689fbbcb68939b51cc4282bcf92deb6",
        "d78cb2b1de66991f8bd6c2a2338d2ff33593e4c7",
        "e7c8cab8a3d42f049800eccb37ccc56d6737b341",
    }
)
USER = re.compile(
    r"(?:[0-9]+\+)?[A-Za-z0-9-]+(?:\[bot\])?@users\.noreply\.github\.com", re.I
)


def github_merge(oid, parents, read):
    """Check only public, GitHub-signed merges into this repository's main."""
    if not re.fullmatch("[0-9a-f]{40}", oid) or len(parents) != 2:
        return False
    item = read(f"commits/{oid}")
    signature = item["commit"]["verification"]
    if not (
        item["sha"] == oid
        and item["committer"]["id"] == 19864447
        and item["committer"]["login"] == "web-flow"
        and item["commit"]["committer"]["email"] == "noreply@github.com"
        and signature["verified"] is True
        and signature["reason"] == "valid"
        and signature["signature"]
        and [p["sha"] for p in item["parents"]] == parents
    ):
        return False
    return any(
        pr["base"]["repo"]["id"] == 1514291560
        and pr["base"]["ref"] == "main"
        and pr["merged_at"]
        and pr["merge_commit_sha"] == oid
        and pr["head"]["sha"] == parents[1]
        for pr in read(f"commits/{oid}/pulls")
    )


def review_history(rows, read=None):
    rejected = reviewed = total = 0
    for row in rows:
        oid, parents, author, committer = row.split("\x00")
        total += 1
        rejected += USER.fullmatch(author) is None
        if USER.fullmatch(committer):
            continue
        if (
            len(parents.split()) == 2
            and committer == "noreply@github.com"
            and (
                oid in MERGES
                or (read is not None and github_merge(oid, parents.split(), read))
            )
        ):
            reviewed += 1
        else:
            rejected += 1
    if not total:
        raise ValueError("Empty history")
    return total, reviewed, rejected


def check_sdk_graph(coordinates):
    names = []
    for coordinate in coordinates:
        group, artifact, version = coordinate.split(":")
        if group == "org.springframework.boot" or group == "org.springframework":
            line = "4.0." if group == "org.springframework.boot" else "7.0."
            if not version.startswith(line):
                raise ValueError("Unexpected Spring line in SDK inventory")
            names.append(f"{artifact}-{version}.jar")
        if artifact == "cacheoncue-spring-boot-starter" or any(
            token in coordinate.lower()
            for token in ("onnxruntime", "catboost", "cacheoncue-ai", "pillow")
        ):
            raise ValueError("Excluded SDK dependency")
    require_fixes(names, "4")


def check_starter_metadata(pom, module):
    """Both Maven and Gradle consumers must get the reviewed Boot 4 starters."""
    import json
    from xml.etree import ElementTree

    expected = {
        ("spring-boot-starter-" + suffix, "4.0.10")
        for suffix in ("jdbc", "webmvc", "actuator")
    }
    maven = {
        (dep.findtext("{*}artifactId"), dep.findtext("{*}version"))
        for dep in ElementTree.fromstring(pom).findall(".//{*}dependency")
        if dep.findtext("{*}groupId") == "org.springframework.boot"
    }
    variants = json.loads(module)["variants"]
    gradle = [
        {
            (dep["module"], dep["version"]["requires"])
            for dep in variant.get("dependencies", [])
            if dep["group"] == "org.springframework.boot"
        }
        for variant in variants
        if variant["name"] in ("apiElements", "runtimeElements")
    ]
    if maven != expected or gradle != [expected, expected]:
        raise ValueError("Unexpected Boot starter metadata")
