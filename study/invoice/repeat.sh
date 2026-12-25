#!/usr/bin/env bash
# Clean scratch run. No project output files are overwritten.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
export OMP_NUM_THREADS=2 OPENBLAS_NUM_THREADS=1
g++ -O3 -std=c++17 "$here/replay.cpp" -o replay
for job in stable:0 stable:100000000 stable:200000000 control:0 calendar:0 mixed:0 miss:0; do
    label=${job%:*}
    seed=${job#*:}
    n=1200000
    if [[ $label == stable ]]; then n=12000000; fi
    scenario=$label
    if [[ $label == control ]]; then scenario=stable; fi
    python3 "$here/generate.py" "$seed" "$n" "$scenario"
    ./replay "$n" >"$label$seed.csv"
    cmp "$here/results/$label$seed.csv" "$label$seed.csv"
done
python3 "$here/report.py" ./*.csv >summary.csv
cmp "$here/summary.csv" summary.csv
echo 'PASS seven paired cases'
