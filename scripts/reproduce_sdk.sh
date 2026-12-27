#!/usr/bin/env bash
# Build only local SDK artifacts from two independent exports of one commit.
set -euo pipefail
cd "$(dirname "$0")/.."
test "$(cat VERSION)" = 3.0.0-RC92
test -z "$(git status --porcelain --untracked-files=normal)" || {
    echo "Use a clean checkout" >&2
    exit 1
}
rev=$(git rev-parse --verify 'HEAD^{commit}')
epoch=$(git show -s --format=%ct "$rev")
export SOURCE_DATE_EPOCH="$epoch" CACHEONCUE_SDK_REVISION="$rev"
export CACHEONCUE_BOOT4_ONLY=1 TZ=UTC
umask 077
mkdir -p build
tmp=$(mktemp -d "$PWD/build/reproduce.XXXXXXXX")
trap 'rm -rf "$tmp"' EXIT
pkg=CacheOnCue-3.0.0-RC92-sdk-preview.zip
for pass in first second; do
    dest="$tmp/$pass"
    mkdir "$dest"
    git archive "$rev" -- . ':(exclude)optional-ai' | tar -xf - -C "$dest"
    (
        cd "$dest"
        bash gradlew --no-daemon --no-build-cache --rerun-tasks -I scripts/resolved.gradle inventoryResolved publish
        python3 -m build --wheel --outdir build/python python
        bash scripts/verify_typescript.sh
        bash scripts/verify_dotnet.sh
        bash scripts/go_consumer.sh
        python3 scripts/sdk_preview.py
        python3 scripts/test_sdk_preview.py
        PYTHONPATH=scripts python3 -c 'from sdk_preview import verify_preview; verify_preview()'
    )
done
for f in "$pkg" "$pkg.sha256" components.cdx.json build-inputs.cdx.json; do
    cmp "$tmp/first/build/$f" "$tmp/second/build/$f"
done
out="$PWD/build/reproduced-$rev"
mkdir "$out"
cp "$tmp/first/build/"{"$pkg","$pkg.sha256",components.cdx.json,build-inputs.cdx.json} "$out/"
printf '%s\n' "$rev" "$epoch" >"$out/source.txt"
(cd "$out" && sha256sum -c "$pkg.sha256")
echo "PASS identical SDK and inventories in $out"
