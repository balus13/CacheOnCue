#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p build
git archive HEAD | tar -x -C "$tmp"
cd "$tmp"
export TZ=UTC DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1
# Only scale the retention loops inside the disposable source archive.
if [[ ${CHECK_HEAP:-} == yes && ${EXTENDED_HEAP:-} == yes ]]; then
    python3 - <<'PYTHON'
from pathlib import Path
for name, marker in (("Inventory.java","i<1024"), ("Inventory.kt","repeat(1024)"),
                     ("load.py","range(1024)"), ("load.mjs","i<1024"),
                     ("load.go","i < 1024"), ("Program.cs","i<1024")):
    path = Path("study", name)
    code = path.read_text()
    if code.count(marker) != 1:
        raise ValueError(name)
    path.write_text(code.replace(marker, marker.replace("1024","8192")))
PYTHON
fi
cp study/Inventory.kt examples/consumer/src/main/kotlin/
cp study/Inventory.java examples/java/src/main/java/
sed -i '/println("TRACE Kotlin/a\        if (System.getenv("TRACE_ONLY") == "yes") return@runBlocking' examples/consumer/src/main/kotlin/Inventory.kt
sed -i '/println("TRACE Java/a\            if ("yes".equals(System.getenv("TRACE_ONLY"))) return;' examples/java/src/main/java/Inventory.java
flags=()
if [[ ${OFFLINE:-no} == yes ]]; then flags+=(--offline); fi
bash gradlew "${flags[@]}" publish
for app in consumer java; do
    bash gradlew "${flags[@]}" -p examples/$app installDist
    find "$tmp/examples/$app/build/install" -path '*/bin/*' -type f ! -name '*.bat' | head -1 > "$app.path"
done
export TRACE="$PWD/conformance/cache.csv"
for app in consumer java; do
    SHARED_TEST=no TRACE_ONLY=yes LOAD_TEST=no "$(cat "$app.path")" | grep -E '^TRACE (Kotlin|Java) 5$'
done
mkdir -p build/feed go/cmd/load
cp study/load.go go/cmd/load/main.go
(cd go && go build -o ../build/load ./cmd/load)
dotnet restore dotnet/CacheOnCue --source "$PWD/build/feed"
dotnet pack dotnet/CacheOnCue --no-restore -c Release -o "$PWD/build/feed"
cp study/Program.cs dotnet/Checks/
dotnet restore dotnet/Checks --source "$PWD/build/feed"
dotnet build dotnet/Checks -c Release --no-restore
(cd typescript && npm ci --ignore-scripts --no-fund --no-audit && npm run build)
export LOAD_TEST=yes PYTHONPATH="$PWD/python/src"
if [[ ${CHECK_HEAP:-} == yes ]]; then bash study/retention.sh; exit 0; fi
if [[ ${SHARED_TEST:-} == yes ]]; then
    timeout 90s "$(cat consumer.path)" | grep -Fx 'SHARED Kotlin 21'
    timeout 90s "$(cat java.path)" | grep -Fx 'SHARED Java 21'
    timeout 90s python3 study/load.py | grep -Fx 'SHARED Python 21'
    timeout 90s build/load | grep -Fx 'SHARED Go 21'
    timeout 90s node study/load.mjs | grep -Fx 'SHARED TypeScript 21'
    timeout 90s dotnet dotnet/Checks/bin/Release/net10.0/Checks.dll | grep -Fx 'SHARED CSharp 21'
    exit 0
fi
python3 study/sdk_audit.py "$root/build"
