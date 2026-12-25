#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
test -s ROLLBACK.md
test -s README.md
test -s deps
# Reject duplicate or unpinned build inputs.
awk 'NF!=3 || $3 !~ /^[0-9]+([.][0-9]+)+$/ {exit 1} {print $2 "-" $3 ".jar"}' deps | LC_ALL=C sort >build/deps.list
awk '{print $2}' checksums | LC_ALL=C sort -u >build/pinned.list
diff -u build/pinned.list build/deps.list
test "$(wc -l <build/deps.list)" -eq 7
# Narrow smoke check. Does not replace an independent rights or security review.
if grep -Eril 'BEGIN .*PRIVATE KEY|AKIA[A-Z0-9]{16}|jdbc:|postgres://|redis://|[[:alnum:]._%+-]+@[[:alnum:].-]+\.[[:alpha:]]{2,}' core local sample testkit tests expected.txt; then
    echo 'Unexpected data marker. Inspect files.' >&2
    exit 1
fi
echo 'T20 PASS local scope: dependency pins, marker scan and rollback instructions'
