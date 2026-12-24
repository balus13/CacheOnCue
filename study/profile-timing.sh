#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp=$(echo .tools/*.jar framework/{prediction,api,core}/build/libs/*-"$(cat VERSION)".jar | tr ' ' :)
java -XX:ActiveProcessorCount=3 -Xmx384m -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -jvm-target 17 -no-reflect -no-stdlib -classpath "$cp" -d "$tmp/profile.jar" study/{Timing,ClockControl}.kt
java -cp "$tmp/profile.jar:$cp" ClockControlKt
for heap in 16 96 96 16; do
    echo HEAP "$heap"
    PROFILE_GC=yes java -XX:-UsePerfData -XX:ActiveProcessorCount=2 "-Xms${heap}m" "-Xmx${heap}m" \
        -XX:+UseG1GC -cp "$tmp/profile.jar:$cp" TimingKt
done
