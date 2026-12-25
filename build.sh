#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p .tools
verify() {
    if command -v sha256sum >/dev/null; then
        sha256sum -c checksums
    else shasum -a 256 -c checksums; fi
}
if [[ ${1:-} == setup ]]; then
    while read -r g a v; do
        f=$a-$v.jar
        curl --retry 2 -fsSL "https://repo.maven.apache.org/maven2/${g//.//}/$a/$v/$f" -o ".tools/$f.tmp"
        mv ".tools/$f.tmp" ".tools/$f"
    done <deps
fi
cp checksums .tools/checksums
(cd .tools && verify)
[[ ${1:-} != setup ]] || exit 0
rm -rf build
mkdir build
lib=.tools/kotlin-stdlib-2.1.21.jar
compiler=
while read -r g a v; do compiler="${compiler:+$compiler:}.tools/$a-$v.jar"; done <deps
compile() {
    java -cp "$compiler" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -Werror -jvm-target 17 -no-reflect -no-stdlib -module-name "$1" -classpath "$lib${2:+:$2}" -d "build/$1.jar" "$1"/src/*.kt
}
compile core
compile testkit build/core.jar
compile local build/core.jar
cp=build/core.jar:build/testkit.jar:build/local.jar
compile sample "$cp"
compile tests "$cp"
python3 notices.py build/*.jar
java -cp "$cp:$lib:build/tests.jar" example.cacheoncue.tests.TestsKt
for i in 1 2; do
    java -cp "$cp:$lib:build/sample.jar" example.cacheoncue.sample.MainKt >"build/run$i.txt"
done
diff -u expected.txt build/run1.txt
diff -u build/run1.txt build/run2.txt
cat build/run1.txt
echo "T13 PASS (two identical runs, golden output)"
bash release-check.sh
