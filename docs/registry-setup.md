# Registry setup for stable 3.x releases

Use individual maintainer accounts. Keep registry credentials, recovery
codes and signing material outside this repository. Before connecting
any account, check the package owner and enable two-factor authentication.
Record only the public package identifier and the result of the check.

## GitHub trust relationships

| Registry | Package | Environment | Workflow file |
| --- | --- | --- | --- |
| PyPI | cacheoncue | pypi | publish-pypi.yml |
| npm | cacheoncue | npm | publish-npm.yml |
| NuGet | CacheOnCue | nuget | publish-nuget.yml |

The PyPI, npm and NuGet workflows require a manual dispatch on the exact
tag matching `v` followed by the contents of `VERSION` and the full reviewed commit SHA. They reject RC sources.
Only the approved publish job can request an identity token. It downloads
the build artifact by ID and checks its file hashes without checking out
the repository. Compare the build summary against the reviewed rehearsal
hashes before approving. Changes to any publisher require reviewing and
updating its SHA-256 in `scripts/private_audit.py`.

Review each exact workflow on the protected default branch before
enabling registry trust. The repository owner is `balus13`,
repository `CacheOnCue`. Use the exact environment and workflow filename
in each policy. Never trust the rehearsal or pull request workflows.
Keep the package permission limited to the intended identifier.

1. [PyPI](https://pypi.org/manage/account/publishing/) supports a pending
   publisher for a new project. Verify the project name and account before
   the first use. The pending entry does not reserve a name.
2. [npm](https://docs.npmjs.com/trusted-publishers/) configures trust in
   the package settings. The maintainer published `cacheoncue@3.0.0` manually from a Mac with 2FA.
   For future versions authorize only the GitHub workflow in the table. Keep 2FA enabled.
3. [NuGet](https://learn.microsoft.com/en-us/nuget/nuget-org/trusted-publishing)
   uses a publishing policy. Check the account, package filter, validity
   and permissions for a new package before the first release.

### Prepare the next release

After merging a reviewed version change, replace the single tag rule in
each environment with the new exact tag. Keep owner review and the ban on
administrator bypass. Never add a wildcard or a branch rule. Run the
guard below from the new checkout before dispatch. An older tag retains
the workflows from its original commit. Never move a published tag.

Each publishing job must run only for its selected stable tag, require
the matching environment and request an OIDC token only in that job.
Review the tag target, unsigned digests and package contents before
manual approval. Run `python3 scripts/registry_guards.py` from a trusted
checkout to check GitHub settings independently.

### Verify npm trust

After reviewing the merged workflow, sign in as the package owner and
inspect existing publishers. If there is no publisher, configure this
relationship once using a current npm CLI with `npm trust` support.

```sh
npm trust list cacheoncue
npm trust github cacheoncue --repo balus13/CacheOnCue --file publish-npm.yml --env npm --allow-publish
npm trust list cacheoncue
```

Stop on an unexpected publisher. Check the owner, repository, workflow
and environment before confirming. No long-lived token is needed by CI.

## Maven Central on the maintainer's Mac

Use a clean checkout of the approved tag with JDK 21, Python 3.12 and
GnuPG. Confirm namespace ownership and the noreply signing fingerprint
independently. The production key stays in `~/.cacheoncue-gpg`.
Set `REVISION` to the independently reviewed full commit SHA.

```sh
export GPG_TTY="$(tty)"
python3 scripts/central_bundle.py --revision "$REVISION"
```

The default checks the remote tag, compares two builds and tests a
disposable key. For an approved release choose one of these modes.

- Add `--sign` to verify every production signature against an isolated
  public keyring and write the Central ZIP under `build/` for manual upload.
- Add `--sign --stage` together to also stage the bundle for validation.
  Enter a Central Portal token username and password at the hidden prompts.
  Review the deployment ID, coordinates, checksums and validation in the
  portal before a separate manual publication decision.

A deployment marker records the attempt before upload. If the request
times out, inspect the portal first. Never retry an uncertain upload or
replace an existing release. Do not commit the bundle, marker or credentials.
