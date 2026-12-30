"""Read the live GitHub gates with an administrator's local gh session."""

from pathlib import Path
import re
import json
import subprocess

REPO = "repos/balus13/CacheOnCue"
ENVIRONMENTS = ("pypi", "npm", "nuget")


def stable_tag(version):
    if not re.fullmatch(r"3\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", version):
        raise ValueError("Expected a stable 3.x version")
    return "v" + version


TAG = stable_tag((Path(__file__).resolve().parents[1] / "VERSION").read_text().strip())


def read(path):
    return json.loads(
        subprocess.check_output(
            ["gh", "api", "--hostname", "github.com", "--method", "GET", REPO + path],
            timeout=60,
        )
    )


def validate(name, env, policies):
    if (
        name not in ENVIRONMENTS
        or env["name"] != name
        or env.get("can_admins_bypass") is not False
    ):
        raise ValueError(f"{name}: review environment and bypass settings")
    if env["deployment_branch_policy"] != {
        "protected_branches": False,
        "custom_branch_policies": True,
    }:
        raise ValueError(f"{name}: expected custom deployment rules")
    reviewers = [
        r for r in env["protection_rules"] if r["type"] == "required_reviewers"
    ]
    if len(reviewers) != 1 or reviewers[0].get("prevent_self_review") is not False:
        raise ValueError(f"{name}: expected manual owner approval")
    if [
        (r["type"], r["reviewer"]["id"], r["reviewer"]["login"])
        for r in reviewers[0]["reviewers"]
    ] != [("User", 3013899, "balus13")]:
        raise ValueError(f"{name}: unexpected approver")
    if policies["total_count"] != 1 or [
        (r["type"], r["name"]) for r in policies["branch_policies"]
    ] != [("tag", TAG)]:
        raise ValueError(f"{name}: expected only tag {TAG}")


if __name__ == "__main__":
    if read("")["id"] != 1514291560:
        raise SystemExit("Unexpected repository")
    for name in ENVIRONMENTS:
        path = "/environments/" + name
        validate(name, read(path), read(path + "/deployment-branch-policies"))
        print(f"PASS {name} / {TAG} / balus13 / no admin bypass")
