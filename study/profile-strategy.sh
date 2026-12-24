#!/usr/bin/env bash
# Run after the prediction module is built. Keep recordings in a private folder.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${1:?Supply a new, private output directory}"
umask 077
mkdir "$1"
out=$(cd "$1" && pwd)
cp=$(echo .tools/kotlin-stdlib*.jar framework/prediction/build/libs/*-"$(cat VERSION)".jar | tr ' ' :)
javac --release 17 -cp "$cp" -d "$out" study/StrategyTiming.java
for n in 1000 10000 100000; do
    java -Xms384m -Xmx384m -XX:ActiveProcessorCount=2 -cp "$out:$cp" StrategyTiming "$n"
done
java -Xms384m -Xmx384m -XX:ActiveProcessorCount=2 \
    "-XX:StartFlightRecording=filename=$out/strategy.jfr,settings=profile" \
    -cp "$out:$cp" StrategyTiming 10000
jfr summary "$out/strategy.jfr"
