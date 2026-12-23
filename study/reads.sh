#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
case "${1:-reads}" in
    reads) fixture=Reads ;;
    shared) fixture=SharedReads ;;
    costs) fixture=StripeCosts ;;
    scale) fixture=ReaderScale ;;
    *) echo "Usage: bash study/reads.sh [shared|costs|scale [revision]]" >&2; exit 2 ;;
esac
out="$PWD/build/reads"
mkdir -p "$out"
tmp=$(mktemp -d)
container=""
trap 'if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null; fi; rm -rf "$tmp"' EXIT
git archive "${2:-HEAD}" | tar -x -C "$tmp"
cd "$tmp"
bash gradlew publish
mkdir -p examples/java/src/main/java/profile
cp "$root/study/$fixture.java" examples/java/src/main/java/profile/
if [[ "$fixture" == SharedReads && -n "${STRIPES:-}" ]]; then
    [[ "$STRIPES" =~ ^[1-9][0-9]*$ ]] || exit 2
    sed "s/\.capacity(1024, 128)/.stripedCapacity(1024, 128, $STRIPES)/" \
        "$root/study/SharedReads.java" >examples/java/src/main/java/profile/SharedReads.java
    grep -q stripedCapacity examples/java/src/main/java/profile/SharedReads.java
fi
cat >>examples/java/build.gradle <<'GRADLE'

dependencies {
    implementation 'org.openjdk.jmh:jmh-core:1.37'
    implementation 'com.github.ben-manes.caffeine:caffeine:3.2.0'
    implementation 'com.google.guava:guava:33.4.8-jre'
    implementation 'io.lettuce:lettuce-core:6.5.5.RELEASE'
    annotationProcessor 'org.openjdk.jmh:jmh-generator-annprocess:1.37'
}
application { mainClass = 'org.openjdk.jmh.Main' }
GRADLE
bash gradlew -p examples/java installDist
launcher=$(find "$tmp/examples/java/build/install" -type f -path '*/bin/*' ! -name '*.bat' | head -1)
cd "$out"
java -version
if [[ "$fixture" == ReaderScale ]]; then
    for readers in 8 16 32; do
        "$launcher" 'profile.ReaderScale.rotate' -foe true -t "$readers" -f 2 -wi 2 -i 4 -w 400ms -r 500ms \
            -prof gc -jvmArgs '-Xms256m -Xmx256m' -rf json -rff "scale-$readers.json"
    done
    exit 0
fi
if [[ "$fixture" == StripeCosts ]]; then
    "$launcher" 'profile.StripeCosts.*' -t 1 -foe true -f 2 -wi 3 -i 4 -w 400ms -r 500ms \
        -prof gc -jvmArgs '-Xms256m -Xmx256m' -rf json -rff costs.json
    exit 0
fi
container=$(docker run --rm -d -p 127.0.0.1::6379 redis:7.4.2-alpine)
REDIS_PORT=$(docker port "$container" 6379/tcp | cut -d: -f2)
export REDIS_PORT
if [[ "$fixture" == SharedReads ]]; then
    files=()
    heap=${HEAP:-256m}
    for threads in ${THREADS:-1 4}; do
        [[ "$threads" == 1 || "$threads" == 4 ]] || exit 2
        files+=("shared-$threads.json")
        "$launcher" "profile.SharedReads.(${BENCHMARKS:-cue|caffeine|redis})" \
            -p "keys=${KEYS:-1,256}" -foe true -t "$threads" -f 2 -wi 3 -i 4 -w 400ms -r 500ms -prof gc \
            -jvmArgs "-Xms$heap -Xmx$heap" -rf json -rff "shared-$threads.json"
    done
    python3 "$root/study/shared_results.py" "${files[@]}"
    exit 0
fi
"$launcher" 'profile.Reads.*' -f 2 -wi 4 -i 5 -w 1s -r 1s -prof gc -rf json -rff reads.json
python3 - <<'PY'
import json
rows = json.load(open("reads.json"))
assert {r["benchmark"].split(".")[-1] for r in rows} == {"cue","caffeine","guava","redis"}
for row in rows:
    m = row["primaryMetric"]
    print("READ_RESULT", row["benchmark"], m["score"], m["scoreError"], row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"])
PY
