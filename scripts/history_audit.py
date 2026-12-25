"""Scan reachable local blobs and commit messages without printing matching data."""

import argparse
from pathlib import Path
import re
import subprocess
import sys


def git(*args):
    return subprocess.check_output(["git", *args])


def suspect(data):
    return bool(
        re.search(
            rb"-----BEGIN (?:RSA |OPENSSH |EC |DSA )?PRIVATE KEY-----|"
            rb"gh[pousr]_[a-zA-Z0-9]{36,}|github_pat_[a-zA-Z0-9_]{50,}|"
            rb"AKIA[A-Z0-9]{16}|xox[baprs]-[0-9A-Za-z-]{20,}",
            data,
        )
    )


if git("rev-parse", "--is-shallow-repository").strip() != b"false":
    sys.exit("Unshallow the checkout first")
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument(
    "--refs", type=Path, help="Trusted git ls-remote --heads --tags --refs snapshot"
)
args = parser.parse_args()
if args.refs:
    expected = set(args.refs.read_bytes().splitlines())
    actual = set(
        git(
            "for-each-ref",
            "--format=%(objectname)%09%(refname)",
            "refs/heads",
            "refs/tags",
        ).splitlines()
    )
    if not expected or actual != expected:
        sys.exit("Branch or tag snapshot mismatch. Use a current full mirror.")
    print("Matched branch and tag snapshot", len(actual))
else:
    print("Local refs only. Upstream coverage unverified.")
targets = git("rev-list", "--objects", "--all", "--no-object-names").splitlines()
with subprocess.Popen(
    ["git", "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE
) as proc:
    count = hits = 0
    for oid in targets:
        proc.stdin.write(oid + b"\n")
        proc.stdin.flush()
        actual, kind, length = proc.stdout.readline().split()
        if actual != oid:
            raise ValueError("Object mismatch")
        content = proc.stdout.read(int(length))
        if proc.stdout.read(1) != b"\n":
            raise ValueError("Incomplete object")
        if kind in (b"blob", b"commit", b"tag"):
            count += 1
            if suspect(content):
                hits += 1
                print("Review object", oid.decode())
    proc.stdin.close()
    if proc.wait():
        sys.exit("Git object read failed")
print("Local objects scanned", count, "matches", hits)
if hits:
    sys.exit(1)
