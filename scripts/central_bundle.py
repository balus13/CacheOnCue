"""Prepare a reproducible Central bundle locally. Never publish automatically."""

import argparse
import base64
import getpass
import hashlib
import http.client
import os
import re
import secrets
import subprocess
import sys
import tempfile
import uuid
import zipfile
from pathlib import Path

from registry_guards import stable_tag
from verify_candidate import ROOT, VERSION, MODULES
from verify_maven_signatures import verify

KEY = "2A20C375C450C1313AD36B15257582EC3D7EE8B8"
HOME = Path.home() / ".cacheoncue-gpg"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def check_revision(revision):
    tag = "refs/tags/" + stable_tag(VERSION)
    if (
        not re.fullmatch("[a-f0-9]{40}", revision)
        or git("rev-parse", "HEAD") != revision
        or git("status", "--porcelain")
    ):
        raise ValueError("Use a clean checkout of the reviewed commit")
    remote = dict(
        (ref, sha)
        for sha, ref in (
            line.split()
            for line in git(
                "ls-remote",
                "https://github.com/balus13/CacheOnCue.git",
                tag,
                tag + "^{}",
            ).splitlines()
        )
    )
    if remote.get(tag + "^{}", remote.get(tag)) != revision:
        raise ValueError("Remote tag mismatch")


def write_bundle(path, repository, entries, public):
    with zipfile.ZipFile(path, "x", zipfile.ZIP_DEFLATED) as archive:
        for file, expected in entries:
            data = file.read_bytes()
            if hashlib.sha256(data).hexdigest() != expected:
                raise ValueError("File changed after rehearsal")
            name = file.relative_to(repository).as_posix()
            sig = Path(str(file) + ".asc")
            signature = sig.read_bytes()
            verify(public, KEY, sig, file)
            if data != file.read_bytes() or signature != sig.read_bytes():
                raise ValueError("File changed during verification")
            archive.writestr(name, data)
            archive.writestr(name + ".asc", signature)
            for alg in ("md5", "sha1", "sha256", "sha512"):
                archive.writestr(
                    name + "." + alg,
                    hashlib.new(alg, data, usedforsecurity=False).hexdigest(),
                )
    with zipfile.ZipFile(path) as z:
        if z.testzip() or len(set(z.namelist())) != 6 * len(entries):
            raise ValueError("Invalid Central archive")


def stage(bundle, marker):
    if not sys.stdin.isatty():
        raise ValueError("Interactive terminal required")
    user = getpass.getpass("Central token username: ")
    password = getpass.getpass("Central token password: ")
    if not user or not password:
        raise ValueError("Missing token")
    auth = base64.b64encode(f"{user}:{password}".encode()).decode()
    boundary = secrets.token_hex(24)
    body = (
        f'--{boundary}\r\nContent-Disposition: form-data; name="bundle"; filename="{bundle.name}"\r\nContent-Type: application/zip\r\n\r\n'.encode()
        + bundle.read_bytes()
        + f"\r\n--{boundary}--\r\n".encode()
    )
    conn = http.client.HTTPSConnection("central.sonatype.com", timeout=180)
    with marker.open("x") as f:
        f.write("Attempt started. Check the Central Portal before retrying.\n")
    try:
        conn.request(
            "POST",
            f"/api/v1/publisher/upload?publishingType=USER_MANAGED&name=CacheOnCue-{VERSION}",
            body,
            {
                "Authorization": "Bearer " + auth,
                "Content-Type": "multipart/form-data; boundary=" + boundary,
            },
        )
        response = conn.getresponse()
        if response.status not in (200, 201):
            raise ValueError(
                f"HTTP {response.status}. Inspect Central before retrying."
            )
        deployment = str(uuid.UUID(response.read(100).decode().strip()))
        marker.write_text(deployment + "\n")
        print("Review validation and approve manually in Central", deployment)
    finally:
        conn.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--revision", required=True)
    parser.add_argument("--sign", action="store_true")
    parser.add_argument("--stage", action="store_true")
    args = parser.parse_args()
    if args.stage and not args.sign:
        parser.error("--stage requires --sign")
    check_revision(args.revision)
    target = ROOT / "build" / f"CacheOnCue-{VERSION}-Central.zip"
    marker = target.with_suffix(".deployment")
    if args.sign and (target.exists() or marker.exists()):
        raise ValueError("Existing release output. Review it before proceeding.")
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        receipt = work / "verified"
        subprocess.run(
            ["bash", "scripts/rehearse_maven.sh"],
            cwd=ROOT,
            check=True,
            env=dict(os.environ, CACHEONCUE_MAVEN_RECEIPT=str(receipt)),
        )
        check_revision(args.revision)
        build = Path(receipt.read_text().strip()) / "build"
        repo = build / "repository"
        entries = []
        for line in (build / "maven.sha256").read_text().splitlines():
            digest, name = line.split("  ", 1)
            file = build.parent / name
            if (
                file.resolve() != file
                or not file.is_relative_to(repo.resolve())
                or file.is_symlink()
                or not re.fullmatch("[a-f0-9]{64}", digest)
            ):
                raise ValueError("Invalid manifest entry")
            entries.append((file, digest))
        if len(set(f for f, _ in entries)) != len(entries) or len(entries) != 5 * len(
            MODULES
        ):
            raise ValueError("Unexpected artifact inventory")
        if not args.sign:
            print("Rehearsal passed. No production signature or upload.")
            return
        public = work / "public"
        public.mkdir(mode=0o700)
        gpg = ["gpg", "--no-options", "--homedir", str(HOME)]
        key = subprocess.check_output([*gpg, "--export", KEY])
        subprocess.run(
            ["gpg", "--no-options", "--homedir", str(public), "--import"],
            input=key,
            check=True,
        )
        for file, digest in entries:
            if hashlib.sha256(file.read_bytes()).hexdigest() != digest:
                raise ValueError("Manifest mismatch")
            subprocess.run(
                [
                    *gpg,
                    "--local-user",
                    KEY + "!",
                    "--armor",
                    "--detach-sign",
                    str(file),
                ],
                check=True,
            )
        write_bundle(target, repo, entries, public)
        print(target, hashlib.sha256(target.read_bytes()).hexdigest())
        if args.stage:
            check_revision(args.revision)
            stage(target, marker)


if __name__ == "__main__":
    main()
