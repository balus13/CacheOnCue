"""Exercise detached signatures in a disposable keyring. No upload or export."""

from pathlib import Path
import subprocess
import tempfile

from check_maven import artifacts
from verify_maven_signatures import verify


def main():
    files = list(artifacts())
    with tempfile.TemporaryDirectory(prefix="coc-") as temp:
        home = Path(temp)
        uid = "CacheOnCue TEST ONLY <3013899+balus13@users.noreply.github.com>"

        def gpg(*args, check=True):
            return subprocess.run(
                [
                    "gpg",
                    "--no-options",
                    "--homedir",
                    temp,
                    "--batch",
                    "--no-auto-key-retrieve",
                    *args,
                ],
                capture_output=True,
                text=True,
                check=check,
            )

        try:
            gpg(
                "--pinentry-mode",
                "loopback",
                "--passphrase",
                "",
                "--quick-generate-key",
                uid,
                "rsa3072",
                "sign",
                "1d",
            )
            keys = gpg("--with-colons", "--list-secret-keys").stdout.splitlines()
            (fingerprint,) = [
                line.split(":")[9] for line in keys if line.startswith("fpr:")
            ]
            for file in files:
                sig = home / (file.name + ".asc")
                gpg(
                    "--local-user",
                    fingerprint,
                    "--armor",
                    "--detach-sign",
                    "--output",
                    sig,
                    file,
                )
                verify(home, fingerprint, sig, file)
            try:
                verify(home, "0" * 40, sig, file)
            except ValueError:
                pass
            else:
                raise ValueError("Unexpected signing key accepted")
            changed = home / "changed"
            changed.write_bytes(file.read_bytes() + b"!")
            bad = gpg("--status-fd", "1", "--verify", sig, changed, check=False)
            if not bad.returncode or "[GNUPG:] BADSIG " not in bad.stdout:
                raise ValueError("Expected rejection of modified bytes")
        finally:
            subprocess.run(
                ["gpgconf", "--homedir", temp, "--kill", "gpg-agent"], check=True
            )
    print(
        f"PASS {len(files)} disposable signatures, changed file rejected, keyring removed"
    )


if __name__ == "__main__":
    main()
