#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
java -version
python3 --version
bash build.sh
sha256sum -c verification/jars.sha256
cmp verification/plans6.csv build/plans6.csv
cmp verification/plans8.csv build/plans8.csv
bash integration/run.sh
sha256sum -c verification/integration.sha256
mkdir -p build/replay
cp simulation/*.py build/replay/
python3 build/replay/compare.py
python3 build/replay/timing.py
diff -r simulation/results build/replay/results
echo "PASS: functional tests, reference builds, fault tests and five CSV files"
