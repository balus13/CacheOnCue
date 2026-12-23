#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
export GOPROXY=off GOSUMDB=off GOWORK=off
go mod init inventory.example/consumer
go mod edit "-replace=github.com/balus13/CacheOnCue/go/v2=$root/go"
go mod edit "-require=github.com/balus13/CacheOnCue/go/v2@v$(cat "$root/go/VERSION")"
cp "$root/go/example_test.go" inventory_test.go
sed -i 's/package cacheoncue_test/package inventory_test/; s/func ExampleNew()/func Example()/' inventory_test.go
go test -count=1 -v .
