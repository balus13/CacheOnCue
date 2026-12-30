"""Verify every Maven signature with an independently supplied signing fingerprint."""

import re
import subprocess
import argparse
from pathlib import Path
from check_maven import artifacts
from registry_guards import stable_tag
from verify_candidate import VERSION


def verify(home, fingerprint, signature, file):
    if not re.fullmatch(r"(?:[A-F0-9]{40}|[A-F0-9]{64})", fingerprint):
        raise ValueError("Provide a full uppercase signing-key fingerprint")
    if signature.is_symlink() or not signature.is_file():
        raise ValueError(f"Missing detached signature for {file.name}")
    result = subprocess.run(
        [
            "gpg",
            "--no-options",
            "--homedir",
            str(home),
            "--batch",
            "--no-auto-key-retrieve",
            "--status-fd",
            "1",
            "--verify",
            str(signature.resolve()),
            str(file.resolve()),
        ],
        check=True,
        capture_output=True,
        text=True,
    )
    records = [
        line.split()
        for line in result.stdout.splitlines()
        if line.startswith("[GNUPG:] ")
    ]
    if [r[2] for r in records if r[1] == "VALIDSIG"] != [fingerprint] or any(
        r[1]
        in {
            "KEYREVOKED",
            "KEYEXPIRED",
            "SIGEXPIRED",
            "EXPSIG",
            "EXPKEYSIG",
            "REVKEYSIG",
            "BADSIG",
            "ERRSIG",
        }
        for r in records
    ):
        raise ValueError(f"Rejected signature for {file.name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--public-keyring", type=Path, required=True)
    parser.add_argument("--signing-fingerprint", required=True)
    args = parser.parse_args()
    stable_tag(VERSION)
    if not args.public_keyring.is_dir():
        parser.error("Use the stable export and a dedicated public keyring")
    files = list(artifacts())
    for file in files:
        verify(
            args.public_keyring,
            args.signing_fingerprint,
            Path(str(file) + ".asc"),
            file,
        )
    print(f"PASS {len(files)} local detached signatures")
