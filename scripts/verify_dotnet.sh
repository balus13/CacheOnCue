#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1
dotnet --version
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export NUGET_PACKAGES="$tmp/packages"
mkdir -p "$tmp/feed"
dotnet restore dotnet/CacheOnCue --source "$tmp/feed"
if [[ -n "${CACHEONCUE_SDK_REVISION:-}" ]]; then
    rev=$CACHEONCUE_SDK_REVISION
    [[ $rev =~ ^[0-9a-f]{40}$ ]]
    pkg="CacheOnCue.$(cat VERSION).nupkg"
    dotnet pack dotnet/CacheOnCue -c Release --no-restore -o "$tmp/raw" \
        -p:RepositoryUrl=https://github.com/balus13/CacheOnCue \
        -p:RepositoryType=git -p:RepositoryCommit="$rev" -p:SourceRevisionId="$rev"
    python3 scripts/normalize_nuget.py "$tmp/raw/$pkg" "$tmp/feed/$pkg" "$rev"
else
    dotnet pack dotnet/CacheOnCue -c Release --no-restore -o "$tmp/feed"
fi
test -f "$tmp/feed/CacheOnCue.$(cat VERSION).nupkg"
unzip -Z1 "$tmp/feed/CacheOnCue.$(cat VERSION).nupkg"
unzip -p "$tmp/feed/CacheOnCue.$(cat VERSION).nupkg" NOTICE | cmp NOTICE -
for project in dotnet/Checks examples/aspnet; do
    dotnet restore "$project" --source "$tmp/feed"
    dotnet build "$project" --configuration Release --no-restore
done
dotnet dotnet/Checks/bin/Release/net10.0/Checks.dll
dotnet examples/aspnet/bin/Release/net10.0/Inventory.dll --test
mkdir -p dotnet/bin
cp "$tmp/feed/"*.nupkg dotnet/bin/
