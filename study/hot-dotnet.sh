#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
cp study/HotRead.cs "$temp/Program.cs"
cp dotnet/CacheOnCue/AsyncCache.cs "$temp/"
sed '/<ItemGroup>/,/<\/ItemGroup>/d' dotnet/Checks/Checks.csproj > "$temp/Hot.csproj"
cd "$temp"
dotnet restore --source "$temp"
dotnet run --no-restore -c Release
