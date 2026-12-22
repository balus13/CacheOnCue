# Hybrid contract v1

This document defines the v1.0.0 interoperability profile introduced in RC6. The JVM library runs locally. The fixtures run without a network service. The [Python SDK](../docs/python.md) also consumes the seven local cache cases directly. A conforming implementation MUST reproduce every expected field in these ordered, synthetic fixtures. Changing an existing decision or a field's meaning requires a new profile version.

## Ownership and failure

The host owns cache keys, access checks, snapshot values, storage, invalidation, demand loads and job execution. An optional external planner may consume pseudonymous events and per-source limits and return proposed work. It MUST NOT require cached payloads. Missing or invalid plans disable new speculative work. Demand reads and manual refresh remain available. A disconnected client MUST NOT infer fresh capacity.

The [v1.1.0 engine](../docs/engine.md) implements the following transport boundary. A transport must carry profile version, isolation domain, source, cycle, cutoff, monotonic plan revision and opaque key. Each proposed job must include tier, due and deadline in UTC. Reject unknown versions, mismatched domains, stale revisions and conflicting plans at the same revision. Exact replays do not grant capacity. Multiple processes need an authoritative allocator or disjoint quotas. The current DispatchBudget is process-local. Transport behavior is exercised by the separate engine tests outside the v1 fixture profile.

## Fixture encoding

Use UTF-8 CSV with one header, no quoting, blank fields or embedded commas. Case names are unique within a file. Parse integers in decimal. Time offsets and epoch seconds are signed integers. Absolute cutoffs are UTC ISO 8601 timestamps. Forecast rows are independent. Cache and admission rows preserve file order. Use the expected column only for comparison.

### [Forecast and preparation](forecast.csv)

Each payment is a distinct, known cycle observation at local noon. Use the cutoff's local month as the target and only the three preceding calendar months. Choose the earliest payment per month. In order, exclude overdue accounts (OVERDUE), missing months (INCOMPLETE) and a day range greater than seven (IRREGULAR). Round the arithmetic mean to the nearest integer and clamp it to the target month's last day. Reject dates before the local cutoff date (PAST).

For each accepted date, emit the date and then BACKING three civil days earlier and HOT one civil day earlier. Both windows run from 01:00 inclusive to 05:00 exclusive in the named IANA zone. Use the earlier instant for overlaps and advance by the gap for nonexistent local times. Omit collapsed or expired windows. Keep the original due time for an open window. Join fields with a vertical bar. Encode windows as `TIER:due:deadline` in epoch seconds. These proposals alone do not authorize dispatch.

### [Admission](admission.csv)

Each cycle label represents a separate source budget over [0, 7200) seconds since the Unix epoch. Each row proposes one HOT job. Apply these checks atomically in order.

1. DEMAND returns DISABLED.
2. Outside either the cycle or [due, deadline) return OUTSIDE_WINDOW.
3. A previously admitted key returns DUPLICATE.
4. Exhausted total returns CYCLE_LIMIT.
5. Exhausted UTC clock hour returns HOUR_LIMIT.
6. Otherwise return ACCEPTED and consume one unit of each limit. Failed execution does not refund capacity.

A budget admits a key once per cycle across tiers. Do not assume that both proposed forecast windows can be charged to one such budget. A separate two-stage execution policy would require explicit accounting.

### [Local reads](cache.csv)

One empty cache, one key, maximum age 60 seconds, no background refresh. The deterministic source returns the next integer starting at 1. READ reuses a snapshot when its age is in [0, 60] seconds. REFRESH forces a load. INVALIDATE_READ removes the snapshot and immediately reads again. The expected value is the returned integer. A clock rollback cannot make a future snapshot eligible.

## Reproduce from the repository root

```sh
./gradlew :cacheoncue-java:test publish
./gradlew -p examples/java clean run conformance
python3 conformance/reference.py
```

The Kotlin tests exercise cohort grouping and the JVM runtime. The standalone Java application consumes the local Maven artifacts and resolves the same windows. They share production code. Python 3.9+ with IANA timezone data independently evaluates the fixture subset. The suite does not establish parity for adaptive learning, distributed coordination, event revisions, arbitrary time zones or network failure handling.

The [Go tests](../go/cache_test.go) use cache.csv to check local freshness, refresh, invalidation and clock rollback. Run `(cd go && go test -race ./...)` from the repository root.

The [Node.js tests](../typescript/test/cache.test.mjs) also replay cache.csv. Run `bash scripts/verify_typescript.sh` from the repository root.

The [C# checks](../dotnet/Checks/Program.cs) replay cache.csv using the locally packaged SDK. Run `bash scripts/verify_dotnet.sh` from the repository root.
