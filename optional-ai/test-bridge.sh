#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac --release 17 -cp "$1" -d "$tmp" cacheoncue-ai/src/main/java/io/github/balus13/cacheoncue/ai/*.java bridge/*.java
java -ea -cp "$tmp:$1" BridgeCheck
