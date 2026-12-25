#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out="$PWD/build/profile"
mkdir -p "$out"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git archive HEAD | tar -x -C "$tmp"
cd "$tmp"
bash gradlew publish
mkdir -p examples/java/src/main/java/profile
cp study/CacheBench.java examples/java/src/main/java/profile/
cat >>examples/java/build.gradle <<'GRADLE'

dependencies {
    implementation 'org.openjdk.jmh:jmh-core:1.37'
    annotationProcessor 'org.openjdk.jmh:jmh-generator-annprocess:1.37'
}
application { mainClass = 'org.openjdk.jmh.Main' }
GRADLE
bash gradlew -p examples/java installDist
launcher=$(find "$tmp/examples/java/build/install" -type f -path '*/bin/*' ! -name '*.bat' | head -1)
cd "$out"
java -version
"$launcher" 'profile.CacheBench.*' -f 2 -wi 4 -i 5 -w 1s -r 1s -prof gc -rf json -rff measurements.json
python3 - <<'PY'
import json
with open('measurements.json') as f:
    rows = json.load(f)
assert len(rows)==3
for row in rows:
    metric=row['primaryMetric']
    print("JMH_RESULT",row['benchmark'].split('.')[-1],metric['score'],metric['scoreError'],
          row['secondaryMetrics']['gc.alloc.rate.norm']['score'])
PY
for method in hit refresh reload; do
    "$launcher" "profile.CacheBench.$method" -f 1 -wi 2 -i 3 -r 1s -w 1s \
        -jvmArgsAppend "-XX:StartFlightRecording=filename=$out/$method.jfr,settings=profile,dumponexit=true"
    jfr print --json --stack-depth 40 --events jdk.ExecutionSample,jdk.ObjectAllocationSample,jdk.ThreadPark "$method.jfr" | python3 "$tmp/study/jfr.py" "$method"
done
