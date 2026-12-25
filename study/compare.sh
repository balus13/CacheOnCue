#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git archive HEAD | tar -x -C "$tmp"
cd "$tmp"
export PYTHONPATH="$PWD/python/src"
# Capture a key only after the real fixed-clock engine has admitted it.
export CACHEONCUE_TRACE_ADMISSION=1
bash gradlew publish :cacheoncue-engine:verifyPython
export PREDICTED
PREDICTED=$(cat build/admitted.txt)
cp study/Compare.java examples/java/src/main/java/
cat >>examples/java/build.gradle <<'GRADLE'

dependencies {
    implementation 'com.github.ben-manes.caffeine:caffeine:3.2.0'
    implementation 'com.google.guava:guava:33.4.8-jre'
}
application { mainClass = 'Compare' }
GRADLE
bash gradlew -p examples/java run
