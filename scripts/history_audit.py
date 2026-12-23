"""Scan reachable local blobs and commit messages without printing matching data."""
import re
import subprocess
import sys

def git(*args):
    return subprocess.check_output(["git", *args])

def suspect(data):
    return bool(re.search(rb"-----BEGIN (?:RSA |OPENSSH |EC |DSA )?PRIVATE KEY-----|"
                          rb"gh[pousr]_[a-zA-Z0-9]{36,}|github_pat_[a-zA-Z0-9_]{50,}|"
                          rb"AKIA[A-Z0-9]{16}|xox[baprs]-[0-9A-Za-z-]{20,}", data))

if git("rev-parse", "--is-shallow-repository").strip() != b"false":
    sys.exit("Unshallow the checkout first")
targets = git("rev-list", "--objects", "--all", "--no-object-names").splitlines()
with subprocess.Popen(["git", "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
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
