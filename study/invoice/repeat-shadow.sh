#!/usr/bin/env bash
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
export OMP_NUM_THREADS=2 OPENBLAS_NUM_THREADS=1
g++ -O3 -std=c++17 "$here/replay.cpp" -o replay
for job in mixed:0 miss:0 calendar:0 stable:0 stable:100000000; do
    label=${job%:*}
    seed=${job#*:}
    n=1200000
    if [[ $label == stable ]]; then n=12000000; fi
    python3 "$here/generate.py" "$seed" "$n" "$label"
    ./replay "$n" --shadow > replay.csv
    cmp "$here/shadow/$label$seed.csv" replay.csv
done
python3 "$here/shadow.py" | diff - "$here/shadow-summary.csv"
