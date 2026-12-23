#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git archive HEAD | tar -x -C "$tmp"
cd "$tmp"
curl -fLsS --proto '=https' --proto-redir '=https' --max-time 120 --max-filesize 80000000 https://raw.githubusercontent.com/bradleyboehmke/completejourney/master/data/transactions.rds -o journey.rds
python3 -m venv env
env/bin/pip install --quiet pyreadr==0.5.9 pandas==2.3.3
env/bin/python validation/journey.py journey.rds "$tmp"
export CASES="$tmp/journey-6" PRIOR_CASES="$tmp/journey-3" PERIODS=6 MONTHLY_PAIRS=yes
cp validation/Replay.kt examples/consumer/src/forecast/kotlin/Forecast.kt
bash gradlew publish
mkdir -p "$root/build"
bash gradlew -p examples/consumer forecast > "$root/build/journey.out"
python3 validation/paired.py "$root/build/journey.out"
