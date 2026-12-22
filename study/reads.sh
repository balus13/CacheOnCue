#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out="$PWD/build/reads"
mkdir -p "$out"
tmp=$(mktemp -d)
container=""
trap 'if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null; fi; rm -rf "$tmp"' EXIT
git archive HEAD | tar -x -C "$tmp"
cd "$tmp"
bash gradlew publish
mkdir -p examples/java/src/main/java/profile
cp study/Reads.java examples/java/src/main/java/profile/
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
container=$(docker run --rm -d -p 127.0.0.1::6379 redis:7.4.2-alpine)
REDIS_PORT=$(docker port "$container" 6379/tcp | cut -d: -f2)
export REDIS_PORT
"$launcher" 'profile.Reads.*' -f 2 -wi 4 -i 5 -w 1s -r 1s -prof gc -rf json -rff reads.json
python3 - <<'PY'
import json
rows = json.load(open("reads.json"))
assert {r["benchmark"].split(".")[-1] for r in rows} == {"cue","caffeine","guava","redis"}
for row in rows:
    m = row["primaryMetric"]
    print("READ_RESULT", row["benchmark"], m["score"], m["scoreError"], row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"])
PY
