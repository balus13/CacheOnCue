#!/usr/bin/env bash
# Run after installing exactly one demo. Unexpected errors must never count as a hold.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ "${1:-}" == 4 ]] || exit 2
python3 scripts/check_spring.py 4 --require-fixes
