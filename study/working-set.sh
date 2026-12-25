#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
root=$PWD
cleanup() {
    if [[ -n ${pid:-} ]]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" || true
    fi
    rm -rf "$tmp"
}
trap cleanup EXIT
export STUDY_PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
export STUDY_KEY=$(python3 -c 'import secrets; print(secrets.token_hex(32))')
printf 'bind 127.0.0.1\nport %s\nrequirepass %s\n' "$STUDY_PORT" "$STUDY_KEY" >"$tmp/redis.conf"
redis-server "$tmp/redis.conf" --save '' --appendonly no --dir "$tmp" >"$tmp/server.log" &
pid=$!
for i in {1..100}; do
    grep -qi "ready to accept connections" "$tmp/server.log" && break
    sleep .05
done
kill -0 "$pid"
git archive HEAD | tar -x -C "$tmp"
cd "$tmp"
bash gradlew publish
cp study/WorkingSet.java examples/java/src/main/java/
sed -n '/^dependencies {$/,/^application { mainClass/p' study/compare.sh | sed "s/'Compare'/'WorkingSet'/" >>examples/java/build.gradle
mkdir -p "$root/build"
timeout 180 bash gradlew -p examples/java run | grep '^WARM,' >"$root/build/working-set.csv"
test "$(wc -l <"$root/build/working-set.csv")" = 64
