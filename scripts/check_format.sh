#!/usr/bin/env bash
# Check tracked files only. Never format generated sources or mutate the checkout.
set -euo pipefail
cd "$(dirname "$0")/.."
git rev-parse --show-toplevel >/dev/null
# The study sources are frozen byte-for-byte. Verify them before formatting checks.
(cd research && sha256sum -c freeze.sha256)
mapfile -d '' -t py < <(git ls-files -z '*.py' '*.ipynb' ':(exclude)research/p5.py' ':(exclude)research/study.py')
mapfile -d '' -t web < <(git ls-files -z '*.ts' '*.mjs' '*.cjs' '*.js' '*.html' ':(exclude)website/google894946c9698f79ff.html')
mapfile -d '' -t shell < <(git ls-files -z '*.sh')
mapfile -d '' -t native < <(git ls-files -z '*.cpp' '*.proto')
mapfile -d '' -t go < <(git ls-files -z '*.go')
mapfile -d '' -t cs < <(git ls-files -z '*.cs')
ruff format --isolated --no-cache --check "${py[@]}"
prettier --no-config --no-editorconfig --check "${web[@]}"
shfmt -i 4 -d "${shell[@]}"
clang-format -style=Google --dry-run --Werror "${native[@]}"
out=$(gofmt -l "${go[@]}")
if [[ -n $out ]]; then
    printf 'Run gofmt on\n%s\n' "$out" >&2
    exit 1
fi
dotnet format whitespace --folder --verify-no-changes --include "${cs[@]}"
echo 'PASS cross-language formatting'
