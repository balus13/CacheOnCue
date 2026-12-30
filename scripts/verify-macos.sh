#!/bin/bash
# Bash 3.2 compatible. No sudo, service registration, or remote publishing.
set -euo pipefail
cd "$(dirname "$0")/.."
pin=$(git rev-parse --verify HEAD)
mode=${1:---smoke}
die() {
    echo "$*" >&2; exit 1
}
usage='bash scripts/verify-macos.sh [--check|--smoke|--day|--notebook|--compose]'
[[ $# -le 1 ]] || die "$usage"
case "$mode" in
--help)
    echo "$usage"; exit 0
    ;;
--check | --smoke | --day | --notebook | --compose) ;;
*) die "$usage" ;;
esac
[[ $(uname -s) == Darwin && $(uname -m) == arm64 && $EUID != 0 ]] ||
    die "Run in a native Apple Silicon terminal as a regular user."
version=$(git show "$pin:VERSION")
[[ $version =~ ^3\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]] || die "Check out the reviewed stable 3.x revision."
command -v brew >/dev/null || die "Homebrew required. See docs/macos.md."
python_prefix="$(brew --prefix python@3.12)"
py="$python_prefix/bin/python3.12"
export JAVA_HOME="$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$python_prefix/libexec/bin:$python_prefix/bin:$PATH" TZ=UTC
unset PYTHONOPTIMIZE PYTHONPATH PYTHONHOME PGHOST PGPORT PGSERVICE PGOPTIONS
[[ -x $py ]] || die "Install python@3.12 with Homebrew."
"$py" -c 'import platform; assert platform.machine()=="arm64" and __debug__'
if [[ $mode != --notebook ]]; then
    [[ -x $JAVA_HOME/bin/javac ]] || die "Install openjdk@21 with Homebrew."
    "$JAVA_HOME/bin/javac" -version | grep '^javac 21[.]'
    /usr/bin/lipo "$JAVA_HOME/bin/java" -verify_arch arm64
fi
if [[ $mode == --compose ]]; then
    docker compose version
    docker info --format '{{.ServerVersion}}'
elif [[ $mode != --notebook ]]; then
    pg="$(brew --prefix postgresql@16)/bin"
    redis="$(brew --prefix redis)/bin/redis-server"
    for exe in "$pg/initdb" "$pg/pg_ctl" "$pg/postgres" "$redis"; do
        [[ -x $exe ]] || die "Install postgresql@16 and redis with Homebrew."
        /usr/bin/lipo "$exe" -verify_arch arm64
    done
    "$pg/postgres" --version
    "$redis" --version
fi
[[ $mode != --check ]] || {
    echo "PASS native prerequisites"; exit 0
}
run=$(mktemp -d "$HOME/CacheOnCue-$version.XXXXXXXX")
echo "Private trial: $run"
echo started >"$run/status"
trap 'code=$?; if ((code)); then echo failed >"$run/status"; fi' EXIT
git archive "$pin" | tar -xf - -C "$run"
cd "$run"
[[ $(cat VERSION) == "$version" ]] || die "Unexpected candidate"
# Prevent idle sleep while this shell lives. Do not alter system settings.
/usr/bin/caffeinate -i -w $$ &
{
    echo "revision=$pin mode=$mode"
    date -u
    sw_vers -productVersion
    "$py" --version
    if [[ $mode == --day || $mode == --smoke ]]; then
        "$pg/postgres" --version
        "$redis" --version
    fi
    if [[ $mode == --notebook ]]; then
        "$py" -m venv .venv
        source .venv/bin/activate
        python -m pip install './python[examples,notebook]'
        python -m unittest discover -s python/tests
        python scripts/run_notebook.py
    else
        echo '2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046  gradle/wrapper/gradle-wrapper.jar' | shasum -a 256 -c -
        "$py" validation/check_center.py
        bash gradlew --no-daemon --max-workers=2 :cacheoncue-prediction:test \
            :cacheoncue-api:publish :cacheoncue-core:publish :cacheoncue-storage:publish \
            :cacheoncue-spring-boot4-starter:publish
        bash gradlew --no-daemon --max-workers=2 -p examples/spring installDist
        "$py" scripts/check_spring.py 4 --require-fixes
        if [[ $mode == --compose ]]; then
            bash examples/spring/verify-compose.sh
        else
            mkdir -p .servers/pg
            ln -s "$pg" .servers/pg/bin
            ln -s "$redis" .servers/redis-server
            export CACHEONCUE_SOAK_CYCLES=1
            if [[ $mode == --day ]]; then export CACHEONCUE_SOAK_CYCLES=720; fi
            "$py" -u integration/soak.py
            grep "^verified cycles=$CACHEONCUE_SOAK_CYCLES " build/soak.status
            shasum -a 256 build/stack.csv >stack.sha256
            "$py" - <<'PY'
import csv
with open("build/stack.csv") as stream:
    rows = list(csv.DictReader(stream))
print("Intervals", len(rows))
for key in ("reads", "errors", "timeouts", "source"):
    print(key, sum(int(r[key]) for r in rows))
print("Worst interval scheduled p99 (ms)", max(float(r["scheduled_p99_ms"]) for r in rows))
PY
        fi
    fi
    date -u
} 2>&1 | tee report.log
echo "verified $mode" >status
if [[ $mode == --day ]]; then "$py" integration/analyze_trial.py . --require-day 2>&1 | tee -a report.log; fi
echo "PASS $mode: $run/report.log"
