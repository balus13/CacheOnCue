#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .servers/pg
if [[ ${1:-} == setup ]]; then
    for path in io/zonky/test/postgres/embedded-postgres-binaries-linux-amd64/16.6.0/embedded-postgres-binaries-linux-amd64-16.6.0.jar com/github/codemonstur/embedded-redis/1.4.3/embedded-redis-1.4.3.jar org/postgresql/postgresql/42.7.12/postgresql-42.7.12.jar; do
        curl --retry 2 -fsSL "https://repo.maven.apache.org/maven2/$path" -o ".servers/${path##*/}"
    done
fi
(
    cd .servers
    sha256sum -c ../integration/pins
    unzip -p embedded-postgres-binaries-linux-amd64-16.6.0.jar '*.txz' | tar -xJ -C pg
    unzip -p embedded-redis-1.4.3.jar '*linux-amd64' >redis-server
    chmod +x redis-server
)
[[ ${1:-} != setup ]] || exit 0
[[ -f build/core.jar ]] || bash build.sh
(
    cd .tools
    sha256sum -c ../checksums
)
export CP="build/core.jar:.tools/kotlin-stdlib-2.1.21.jar:.servers/postgresql-42.7.12.jar"
compiler=$(awk '{gsub(/[.]/,"/",$1); print ".tools/" $2 "-" $3 ".jar"}' deps | paste -sd: -)
java -cp "$compiler" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -Werror -jvm-target 17 -no-stdlib -no-reflect -module-name integration -classpath "$CP" -d build/integration.jar integration/src/*.kt
python3 notices.py build/integration.jar
python3 integration/probe.py
