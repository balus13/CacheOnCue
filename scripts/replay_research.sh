#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
(cd research && sha256sum -c freeze.sha256)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp research/{p5,study,audit}.py "$tmp/"
(cd "$tmp" && python3 study.py && python3 audit.py)
for table in plans results summary; do cmp "research/$table.csv" "$tmp/$table.csv"; done
echo 'PASS 3 research outputs'
