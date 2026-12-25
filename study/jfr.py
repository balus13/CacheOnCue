"""Summarize separate JFR runs without copying recordings outside the runner."""

import collections
import json
import sys

events = collections.defaultdict(collections.Counter)
for event in json.load(sys.stdin)["recording"]["events"]:
    kind = event["type"].split(".")[-1]
    values = event["values"]
    frames = (values.get("stackTrace") or {}).get("frames") or []
    if not frames:
        continue
    methods = [
        f["method"]["type"]["name"].replace("/", ".") + "." + f["method"]["name"]
        for f in frames
    ]
    if not any(
        m.startswith(("profile.", "io.github.balus13.cacheoncue.")) for m in methods
    ):
        continue
    name = methods[0]
    if kind == "ObjectAllocationSample":
        name = values["objectClass"]["name"]
    events[kind][name] += 1
assert events
for kind, counts in events.items():
    print("JFR_RESULT", sys.argv[1], kind, sum(counts.values()), counts.most_common(5))
