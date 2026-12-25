#!/usr/bin/env bash
# Execute in disposable worktrees. A local Maven repository contains all JVM artifacts.
set -euo pipefail
cd "$(dirname "$0")/.."
export TZ=UTC DOTNET_CLI_TELEMETRY_OPTOUT=1
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
root=$PWD
export TRACE="$root/conformance/cache.csv"
for rev in old new; do
    target="$tmp/$rev"
    mkdir -p "$target"
    ref=HEAD
    if [[ "$rev" == old ]]; then ref=742ba30dbdfbcebf87f2d8f01370d3d448a4311f; fi
    git archive "$ref" | tar -x -C "$target"
    cd "$target"
    cp "$root/study/Inventory.kt" examples/consumer/src/main/kotlin/
    cp "$root/study/Inventory.java" examples/java/src/main/java/
    bash gradlew publish
    for app in consumer java; do
        bash gradlew -p examples/$app installDist
        find "$target/examples/$app/build/install" -path '*/bin/*' -type f ! -name '*.bat' | head -1 >"$tmp/$rev-$app"
    done
    cd "$root"
done
for rev in old new new old; do
    for app in consumer java; do
        echo "REV $rev"
        "$(cat "$tmp/$rev-$app")"
    done
done
cd "$tmp/new"
mkdir -p build/feed go/cmd/load
cp "$root/study/load.go" go/cmd/load/main.go
(cd go && go build -o ../build/load ./cmd/load)
dotnet restore dotnet/CacheOnCue --source "$PWD/build/feed"
dotnet pack dotnet/CacheOnCue --no-restore -c Release -o build/feed
cp "$root/study/Program.cs" dotnet/Checks/
dotnet restore dotnet/Checks --source "$PWD/build/feed"
dotnet build dotnet/Checks -c Release --no-restore
(cd typescript && npm ci --ignore-scripts --no-fund --no-audit && npm run build)
export LOAD_TEST=yes PYTHONPATH=python/src
for round in 1 2 3; do
    echo "ROUND $round"
    /usr/bin/time -f 'RSS Kotlin %M' "$(cat "$tmp/new-consumer")"
    /usr/bin/time -f 'RSS Java %M' "$(cat "$tmp/new-java")"
    /usr/bin/time -f 'RSS Python %M' python3 study/load.py
    /usr/bin/time -f 'RSS Go %M' build/load
    /usr/bin/time -f 'RSS TypeScript %M' node study/load.mjs
    /usr/bin/time -f 'RSS CSharp %M' dotnet dotnet/Checks/bin/Release/net10.0/Checks.dll
done
