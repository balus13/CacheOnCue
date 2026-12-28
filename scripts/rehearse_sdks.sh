#!/usr/bin/env bash
# Two local, unsigned builds of the same stable export. No registry writes.
set -euo pipefail
cd "$(dirname "$0")/.."
export TZ=UTC DOTNET_CLI_TELEMETRY_OPTOUT=1
rev=$(git rev-parse HEAD)
epoch=$(git show -s --format=%ct "$rev")
export CACHEONCUE_SDK_REVISION="$rev" SOURCE_DATE_EPOCH="$epoch"
for pass in 1 2; do
    output=$(python3 scripts/package_mode.py --export release)
    dir=$(tail -1 <<<"$output")
    test "$(git rev-parse HEAD)" = "$rev"
    (
        cd "$dir"
        python3 -m build --outdir build/python python
        python3 scripts/normalize_sdist.py
        python3 -m twine check --strict build/python/*
        python3 -m pip install --force-reinstall --no-deps build/python/*.whl
        python3 -m pip check
        python3 -m unittest discover -s python/tests -v
        python3 scripts/run_notebook.py
        bash scripts/verify_typescript.sh
        dotnet new globaljson --sdk-version 10.0.100 --roll-forward latestFeature
        bash scripts/verify_dotnet.sh
        rm global.json
        dotnet new globaljson --sdk-version 11.0.100 --roll-forward latestFeature
        python3 scripts/dotnet_consumer.py
        bash scripts/go_consumer.sh
        version=$(cat VERSION)
        sha256sum "build/python/cacheoncue-$version.tar.gz" \
            "build/python/cacheoncue-$version-py3-none-any.whl" \
            "typescript/build/cacheoncue-$version.tgz" \
            "dotnet/bin/CacheOnCue.$version.nupkg" >build/sdk.sha256
        python3 scripts/build_evidence.py sdk "$rev"
    )
    if [[ $pass == 1 ]]; then
        first="$dir"
    else
        diff -u "$first/build/sdk.sha256" "$dir/build/sdk.sha256"
        cmp "$first/build/sdk.cdx.json" "$dir/build/sdk.cdx.json"
        cmp "$first/build/sdk.evidence.json" "$dir/build/sdk.evidence.json"
        cat "$dir/build/sdk.sha256"
    fi
done
