#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
node -e 'if (Number(process.versions.node.split(".")[0]) < 22) throw Error("Node 22 or later required")'
node -v
# Use an isolated working copy so dependency files never enter the source archive.
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp"/{typescript,examples/nestjs,examples/engine,conformance}
cp -R typescript/{README.md,src,test,tsconfig.json,package.json,package-lock.json} "$tmp/typescript/"
cp LICENSE NOTICE "$tmp/typescript/"
cp examples/nestjs/{inventory.ts,tsconfig.json,package.json,package-lock.json} "$tmp/examples/nestjs/"
cp conformance/cache.csv "$tmp/conformance/"
cp examples/engine/plan.json "$tmp/examples/engine/"
(
    cd "$tmp/typescript"
    npm ci --ignore-scripts --no-fund --no-audit
    npm test
    npm pack --ignore-scripts
    mkdir "$tmp/consumer"
    cp cacheoncue-*.tgz "$tmp/consumer/"
    (
        cd "$tmp/consumer"
        npm install --offline --ignore-scripts --no-fund --no-audit ./cacheoncue-*.tgz
        sed -n '/^```ts$/,/^```$/p' node_modules/cacheoncue/README.md | sed '1d;$d' > example.mjs
        test "$(node example.mjs)" = 17
    )
)
(
    cd "$tmp/examples/nestjs"
    npm ci --ignore-scripts --no-audit --no-fund --install-links
    npm test
)
mkdir -p typescript/dist typescript/build
cp "$tmp"/typescript/cacheoncue-*.tgz typescript/build/
cp "$tmp"/typescript/dist/* typescript/dist/
