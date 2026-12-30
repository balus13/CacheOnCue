#!/usr/bin/env bash
# Compare only the versioned module files. Repository indexes contain timestamps.
set -euo pipefail
cd "$(dirname "$0")/.."
export TZ=UTC
rev=$(git rev-parse HEAD)
for pass in 1 2; do
    output=$(python3 scripts/package_mode.py --export release)
    dir=$(tail -1 <<<"$output")
    test "$(git rev-parse HEAD)" = "$rev"
    (
        cd "$dir"
        ./gradlew --no-daemon --no-build-cache --max-workers=2 -PcentralDocs publishAllPublicationsToMavenRepository
        python3 scripts/check_maven.py
        python3 scripts/check_jvm_api.py
        PYTHONPATH=scripts python3 - <<'PY' >build/maven.sha256
from check_maven import artifacts
from verify_candidate import ROOT, artifacts as inspect, digest

inspect(ROOT)
for path in sorted(artifacts()):
    print(digest(path), path.relative_to(ROOT), sep="  ")
PY
        python3 scripts/build_evidence.py maven "$rev"
    )
    if [[ $pass == 1 ]]; then
        first="$dir"
    else
        diff -u "$first/build/maven.sha256" "$dir/build/maven.sha256"
        cmp "$first/build/maven.cdx.json" "$dir/build/maven.cdx.json"
        cmp "$first/build/maven.evidence.json" "$dir/build/maven.evidence.json"
        cat "$dir/build/maven.sha256"
        python3 "$dir/scripts/test_maven_signatures.py"
    fi
done
if [[ -n ${CACHEONCUE_MAVEN_RECEIPT:-} ]]; then
    printf '%s\n' "$dir" >"$CACHEONCUE_MAVEN_RECEIPT"
fi
