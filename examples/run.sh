#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
[[ -f build/core.jar ]] || bash build.sh
(cd .tools && sha256sum -c ../checksums >/dev/null)
compiler=$(awk '{print ".tools/" $2 "-" $3 ".jar"}' deps | paste -sd: -)
cp="build/core.jar:.tools/kotlin-stdlib-2.1.21.jar"
java -cp "$compiler" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -Werror -jvm-target 17 -no-reflect -no-stdlib -classpath "$cp" -d build/visit.jar examples/PlanVisit.kt
python3 notices.py build/visit.jar
java -cp "$cp:build/visit.jar" PlanVisitKt | tee build/visit.txt
diff -u examples/expected.txt build/visit.txt
sha256sum -c verification/visit.sha256
