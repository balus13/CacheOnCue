#!/usr/bin/env bash
# Install formatter tooling into a disposable directory, outside the project.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
python3 -m venv "$tmp/tools"
"$tmp/tools/bin/python" -m pip install --only-binary=:all: --disable-pip-version-check \
    ruff==0.17.8 shfmt-py==4.3.0 clang-format==23.1.8
npm install --prefix "$tmp" --ignore-scripts --no-audit --no-fund --no-save prettier@3.10.3
export PATH="$tmp/tools/bin:$tmp/node_modules/.bin:$PATH"
bash scripts/check_format.sh
