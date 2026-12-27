#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${CACHEONCUE_ORT_JAR:?Set an absolute path to the reviewed ONNX Runtime Java JAR}"
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=2
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
python3 -m pip check
python3 training/test_numeric.py
python3 training/retrain.py --demo "$tmp/versions"
javac --release 17 -cp "$CACHEONCUE_ORT_JAR" -d "$tmp" \
    cacheoncue-ai/src/main/java/io/github/balus13/cacheoncue/ai/*.java \
    cacheoncue-ai-onnx/src/main/java/io/github/balus13/cacheoncue/ai/*.java \
    Check.java CalendarCheck.java OnnxCheck.java
for period in 9 10; do
    java -ea -cp "$tmp" Check "$tmp/versions/$period"
    java -ea -cp "$tmp:$CACHEONCUE_ORT_JAR" OnnxCheck "$tmp/versions/$period"
done
python3 training/test_numeric.py --calendar "$tmp"
java -ea -cp "$tmp" CalendarCheck "$tmp/calendar.txt" "$tmp/calendar.check"
