#!/usr/bin/env bash
# A local subset of Verify. Never clean the developer's worktree or write to a registry.
set -euo pipefail
cd "$(dirname "$0")/.."
mode=${1:---source}
[[ $# -le 1 && ( $mode == --source || $mode == --jvm ) ]] || { echo "Usage: bash scripts/local-ci.sh [--source|--jvm]" >&2; exit 2; }
revision=$(git rev-parse --verify HEAD)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git clone --quiet --no-local --no-checkout . "$work/repo"
cd "$work/repo"
git checkout --quiet --detach "$revision"
echo "LOCAL revision=$revision mode=$mode"
bash scripts/ci_source.sh
if [[ $mode == --jvm ]]; then
    for major in 17 21; do
        var=JAVA_HOME_${major}_X64
        export JAVA_HOME="${!var:?Set both JDK home variables}"
        export PATH="$JAVA_HOME/bin:$PATH"
        javac -version | grep "^javac $major[.]"
        if [[ $major == 17 ]]; then export TZ=Asia/Tokyo; else export TZ=UTC; fi
        flags=()
        if [[ ${OFFLINE:-no} == yes ]]; then flags+=(--offline); fi
        bash gradlew "${flags[@]}" clean test publish
        python3 scripts/check_jvm_api.py
        for line in 3 4; do
            args=()
            if [[ $line == 3 ]]; then args+=(-PbootLine=3); fi
            bash gradlew "${flags[@]}" -p examples/spring "${args[@]}" clean installDist verifyExclusiveStarters
            bash scripts/ci_spring.sh "$line"
        done
    done
fi
echo "PASS local $mode $revision"
