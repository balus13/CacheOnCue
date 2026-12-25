#!/usr/bin/env bash
# Run after installing exactly one demo. Unexpected errors must never count as a hold.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in
4) python3 scripts/check_spring.py 4 --require-fixes ;;
3)
    python3 scripts/check_spring.py 3
    if result=$(python3 scripts/check_spring_host.py 3 examples/spring/build/install/cacheoncue-demo/lib --require-fixes 2>&1); then
        echo "Boot 3 no longer blocked. Review the advisory policy." >&2
        exit 1
    else
        code=$?
    fi
    if [[ $code != 2 || $result != *"Review spring-boot-3.5.16.jar against 3.5.18"* ]]; then
        echo "$result" >&2
        exit 1
    fi
    echo "PASS expected distribution hold for the experimental Boot 3 example"
    ;;
*) exit 2 ;;
esac
