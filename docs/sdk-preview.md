# Local SDK preview

The preview packages the six language SDKs for local evaluation. The full
source archive contains the optional training project. The SDK ZIP uses
an explicit file list and omits the trainer, optional scoring modules,
and model files. External JVM dependencies are resolved by
the consuming application. The ZIP is not an offline dependency mirror.

## Reproduce the SDK before distribution

Use the Linux prerequisites below with the Python build frontend installed.
From a clean Git checkout, run `bash scripts/reproduce_sdk.sh`. Use a fresh
checkout for each invocation. Existing output directories are preserved.
The script exports HEAD twice without optional AI, sets SOURCE_DATE_EPOCH
from the commit time and embeds the full commit ID in NuGet metadata.
It normalizes only the expected unsigned 3.0.0 package before consumer tests.
The two local Gradle builds bypass the task cache. Dependency downloads
may be shared. Use identical toolchains and dependency versions for comparisons.

The SDK ZIP, checksum, two inventories and source revision with Unix timestamp
appear under `build/reproduced-<commit>/` after byte comparison. Nothing is
signed or uploaded. The single-pass workflow below is for development only.

## Build from a clean checkout

Use Linux, Python 3.12 with pip and venv, JDK 21, Node 22 or later, .NET 10,
Go 1.22 or later, Bash and unzip. Run from the repository root. To demonstrate
independence, extract only the non-AI sources into a new directory.

```bash
set -euo pipefail
dest="$(mktemp -d)"
git archive HEAD -- . ':(exclude)optional-ai' | tar -xf - -C "$dest"
cd "$dest"
bash gradlew -I scripts/resolved.gradle inventoryResolved publish
python3 -m venv .venv
.venv/bin/python -m pip wheel --no-deps ./python -w build/python
bash scripts/verify_typescript.sh
bash scripts/verify_dotnet.sh
bash scripts/go_consumer.sh
bash gradlew -p examples/java run
bash gradlew -p examples/consumer run forecast
python3 scripts/sdk_preview.py
python3 scripts/test_sdk_preview.py
echo "$dest/build"
```

The Gradle publish task writes to the local build directory. Keep the
result private. Inspect the [third-party notices](../THIRD_PARTY.md)
before any redistribution.

## Review the Boot 4 SDK ZIP

Use a clean, full Git checkout for this check. Run the build commands above
from the Gradle inventory step onward in the checkout itself.
The separate tar extraction has no Git history. Keep the virtual environment
outside the working tree. Then run the following from the checkout.

```bash
python3 scripts/private_audit.py --sdk-check
```

This verifies HEAD identities, Spring versions in the resolved inventory,
the exact SDK file list and bytes against the local build, and its digest.
Build inputs must be trusted. The result applies only to the SDK ZIP.
The full source ZIP includes optional AI
sources. Keep the full distribution under the separate `--public-check`
policy. Neither command publishes artifacts or changes repository visibility.

## Verify a saved copy

Obtain the expected SHA-256 separately from the trusted build record. For
a local comparison, set EXPECTED_SHA256 to that value and run in the build
directory.

```bash
set -euo pipefail
file=CacheOnCue-3.0.0-sdk-preview.zip
printf '%s  %s\n' "${EXPECTED_SHA256:?missing trusted digest}" "$file" | sha256sum -c -
target="$(mktemp -d)"
unzip -q "$file" -d "$target"
(cd "$target" && sha256sum -c SHA256SUMS)
```

On macOS use `shasum -a 256 -c -` and `shasum -a 256 -c SHA256SUMS`.
A checksum beside an archive cannot establish who produced it. No signing
key or attestation is included. Validate the origin separately before use.

## Inventory scope

- `components.cdx.json` covers 14 first-party JVM modules and the Python,
  .NET, npm and Go SDKs. The internal manifest also covers individual Go
  source files, Maven metadata and source JARs.
- `build-inputs.cdx.json` covers the resolved JVM compile, runtime and
  test graphs and npm locks for the SDK and NestJS example. This flat
  inventory excludes system packages, build plugins, Python extras,
  the training stack and dependencies supplied by the consuming host.

The [release status](../RELEASE.md) describes verification limits.

## Preparing SDK inputs without uploading

Use a clean checkout. Run `python3 scripts/package_mode.py` to check VERSION
against the SDK manifests, lockfiles, examples and Helm appVersion. Run
`python3 scripts/package_mode.py --export preview` for a protected copy or
`python3 scripts/package_mode.py --export release` to rehearse the final SDK
version locally. Each command prints a new directory under build/. Keep that
directory local. Neither command contacts a registry or changes the checkout.

Only the release export strips any RC suffix, removes the Python upload
classifier and sets the TypeScript SDK's private flag to false. NestJS stays
private and Go keeps its separate version and /v2 path. The export is for
building SDK packages. It is not a release tag or a final documentation tree.
The regular SDK preview checks intentionally reject release manifests.

### Maven documentation rehearsal

In the local release export, use JDK 21 and run:

```bash
./gradlew --no-daemon -PcentralDocs publishAllPublicationsToMavenRepository
python3 scripts/check_maven.py
```

The Gradle destination is the export's own `build/repository`. The opt-in
profile resolves Dokka 2.3.0 and packages HTML API references for Java and
Kotlin using the javadoc classifier. The regular preview does not require
Dokka. Check the POM for each module and verify the binary, sources, API
documentation and Gradle metadata against their checksums. These local
checks do not sign files, validate namespace ownership or contact the
Central Portal.

For a disposable signature test, run `python3 scripts/test_maven_signatures.py`
in the same export with GnuPG installed. The test creates a one-day test
key in an isolated directory, validates each detached signature against
its fingerprint, rejects a changed file and removes the directory.
The production signing key stays on the maintainer's Mac. Never add it
to the repository, the runner or the local export. The rehearsal produces
no persistent signatures and grants no publication rights.

### Release rehearsal

The read-only Release rehearsal workflow runs for pull requests and can
be dispatched manually once merged. It runs two local builds from the
same Git revision on each runner. It compares the versioned Maven files
(including documentation), Python wheel and source distribution, npm
tarball and NuGet package byte for byte using SHA-256. The Go consumer
continues to use the independent /v2 module.

The Python source archive has fixed member order, ownership, modes and
timestamps. The normalizer compares file contents before replacement.
The NuGet build embeds the source revision. Check the workflow log for
the unsigned digests. Neither job stores an artifact or uses registry
credentials. Matching hashes only cover repeated builds in that runner
environment. They do not establish reproducibility across toolchain versions.

### Check registry approval gates

Before any distribution decision, a maintainer with administrative read
access can run `python3 scripts/registry_guards.py` from a trusted checkout
using an authenticated GitHub CLI. It makes only GET requests. Each of
`pypi`, `npm` and `nuget` must accept only the exact stable tag derived from `VERSION`.
The owner must review each deployment and may approve their own run.
Administrative bypass is disabled. A branch with the same name does not qualify.

A passing check covers GitHub settings only. Each publishing job must
reference its matching environment, and the registry must independently
trust the correct repository, workflow and environment. The read-only
rehearsal does not request an identity token or use these environments.

### Inspect local build evidence

Each rehearsal export writes two reports under its own build directory.
The files named `maven.cdx.json` and `sdk.cdx.json` inventory the 14 JVM
binaries and three SDK packages respectively. The Python component hash
refers to the wheel. These CycloneDX files list first-party components.
They do not enumerate transitive dependencies or independently versioned Go code.

The corresponding `maven.evidence.json` and `sdk.evidence.json` record
the Git revision used for the local export, the export operation, the
inventory digest and SHA-256 for all 70 Maven files and four SDK files,
including the Python source archive. Each job compares the reports from
both builds. This evidence is unsigned. It does not authenticate a release
or replace registry provenance. CI retains only log output.
