# Registry setup for 3.0.0

Use individual maintainer accounts. Keep registry credentials, recovery
codes and signing material outside this repository. Before connecting
any account, check the package owner and enable two-factor authentication.
Record only the public package identifier and the result of the check.

## Planned GitHub trust relationships

| Registry | Package | Environment | Workflow file |
| --- | --- | --- | --- |
| PyPI | cacheoncue | pypi | publish-pypi.yml |
| npm | cacheoncue | npm | publish-npm.yml |
| NuGet | CacheOnCue | nuget | publish-nuget.yml |

The PyPI and NuGet workflows require a manual dispatch on the exact
`v3.0.0` tag and the full reviewed commit SHA. They reject RC sources.
Only the approved publish job can request an identity token. It downloads
the build artifact by ID and checks its file hashes without checking out
the repository. Compare the build summary against the reviewed rehearsal
hashes before approving. Changes to either file require reviewing and
updating its SHA-256 in `scripts/private_audit.py`.

The npm workflow name is proposed only. No npm publisher is installed.
Review each exact workflow on the protected default branch before
enabling registry trust. The repository owner is `balus13`,
repository `CacheOnCue`. Use the exact environment and workflow filename
in each policy. Never trust the rehearsal or pull request workflows.
Keep the package permission limited to the intended identifier.

1. [PyPI](https://pypi.org/manage/account/publishing/) supports a pending
   publisher for a new project. Verify the project name and account before
   the first use. The pending entry does not reserve a name.
2. [npm](https://docs.npmjs.com/trusted-publishers/) configures trust in
   the package settings. The first release of `cacheoncue` requires
   separate approval and a manual
   publish of the reviewed tarball from the maintainer’s Mac with 2FA.
   Configure trusted publishing from package settings after that first release.
3. [NuGet](https://learn.microsoft.com/en-us/nuget/nuget-org/trusted-publishing)
   uses a publishing policy. Check the account, package filter, validity
   and permissions for a new package before the first release.

Each publishing job must run only for the exact tag `v3.0.0`, require
the matching environment and request an OIDC token only in that job.
Review the tag target, unsigned digests and package contents before
manual approval. Run `python3 scripts/registry_guards.py` from a trusted
checkout to check GitHub settings independently.

## Maven verification on the maintainer's Mac

Use a dedicated, passphrase-protected signing key with the maintainer's
GitHub noreply identity. Keep the private key on the Mac. Confirm namespace
ownership and the signing subkey fingerprint independently. Do not use
the disposable rehearsal key for distribution.

After a separately approved signing step, place each detached signature
next to its file with an additional `.asc` extension. From the stable
export, verify using a separate GnuPG home containing only the reviewed
public key. Supply the full uppercase fingerprint of the actual signing
key or subkey, without spaces.

```sh
python3 scripts/verify_maven_signatures.py \
    --public-keyring "$PUBLIC_GNUPGHOME" \
    --signing-fingerprint "$SIGNING_FINGERPRINT"
```

The verifier checks the local Maven files and the signer on each signature.
It does not generate a production key, sign packages or contact a registry.
