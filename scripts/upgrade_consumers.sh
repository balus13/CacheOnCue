#!/usr/bin/env bash
# Compile 2.20.0 consumers once. Run the same bytecode on both classpaths.
set -euo pipefail
old=$(realpath "$1")
tools=$(realpath "$2")
cd "$(dirname "$0")/.."
test "$(cat "$old/VERSION")" = 2.20.0
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
jars() {
    local root=$1 version file name
    version=$(cat "$root/VERSION")
    for name in api core java billing cohorts prediction; do
        file="$root/framework/$name/build/libs/cacheoncue-$name-$version.jar"
        test -f "$file" || {
            echo "Missing $file" >&2; return 1
        }
        printf '%s:' "$file"
    done
    printf '%s' "$tools/kotlin-stdlib-2.1.21.jar:$tools/kotlinx-coroutines-core-jvm-1.8.0.jar"
}
before=$(jars "$old")
after=$(jars "$PWD")
javac --release 17 -cp "$before" -d "$work/java" "$old/examples/java/src/main/java/Inventory.java"
java -cp "$tools/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -no-reflect -no-stdlib \
    -classpath "$before" -d "$work/kotlin" "$old/examples/consumer/src/main/kotlin/Inventory.kt" \
    "$old/examples/consumer/src/forecast/kotlin/Forecast.kt" scripts/UpgradeProbability.kt
for cp in "$before" "$after"; do
    java -cp "$work/java:$cp" Inventory
    java -cp "$work/kotlin:$cp" InventoryKt
    java -cp "$work/kotlin:$cp" ForecastKt
    java -cp "$work/kotlin:$cp" UpgradeProbabilityKt
done
