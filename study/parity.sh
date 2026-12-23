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
cp study/Inventory.kt examples/consumer/src/main/kotlin/
cp study/Inventory.java examples/java/src/main/java/
sed -i '/println("TRACE Kotlin/a\        if (System.getenv("TRACE_ONLY") == "yes") return@runBlocking' examples/consumer/src/main/kotlin/Inventory.kt
sed -i '/println("TRACE Java/a\            if ("yes".equals(System.getenv("TRACE_ONLY"))) return;' examples/java/src/main/java/Inventory.java
bash gradlew publish
for app in consumer java; do
    bash gradlew -p examples/$app installDist
    find "$tmp/examples/$app/build/install" -path '*/bin/*' -type f ! -name '*.bat' | head -1 > "$app.path"
done
export TRACE="$PWD/conformance/cache.csv"
python3 study/parity.py > "$TRACE"
expected=$(tail -1 "$TRACE" | cut -d, -f4)
for app in consumer java; do
    TRACE_ONLY=yes LOAD_TEST=no "$(cat "$app.path")" | grep -E "^TRACE (Kotlin|Java) $expected$"
done
export PYTHONPATH="$PWD/python/src"
python3 -m unittest discover -s python/tests -p test_cache.py -v
(cd go && go test -race -count=1 ./...)
bash scripts/verify_typescript.sh
bash scripts/verify_dotnet.sh
echo "PASS extended trace: 2048 operations per SDK, $expected loads"
