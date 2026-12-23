# Cross-language cache policy

Since 1.5.1 background refresh is opt-in. JVM callers previously relying on the default should set refreshAfter to Duration.ofMinutes(15). Python callers should pass refresh_after=900. Go, Node.js and .NET keep their existing disabled default. Explicitly configure max age, loader timeout, capacity and concurrency for comparable workloads.

The age interval is closed at both ends. A future verification timestamp requires a reload. Pending and concurrency are independently positive. Effective source parallelism cannot exceed either bound. Invalidating a key removes the entry immediately and prevents a detached result from restoring it. Detached work continues to count toward pending until it settles. JVM also attempts cancellation. Loader code must cooperate with timeout and shutdown. The Python SDK checks the monotonic deadline before committing even if cancellation is suppressed.

Send canonical UTC job timestamps ending in Z with at most three fractional digits. A job is eligible from its due instant up to, but excluding, its deadline. Invalid plans cannot trigger dispatch. HTTP 409 on a claim now means skipped (false). JVM FAILED_PRECONDITION means no preparation. Plan submission errors retain native return and exception conventions. On transport errors, stop speculative work and never automatically replay an ambiguous claim.

Use npm ci with the checked-in lockfiles and --install-links for the separate NestJS consumer. Run bash scripts/verify_typescript.sh from the checkout root.

## Extended local audit

Run `bash study/parity.sh` from a committed Linux checkout with the Verify tools.
It replaces the fixture only inside a temporary archive. The seeded 2,048 operations
include time reversal, equal timestamps, boundary ages, manual refresh and invalidation.
Each driver compares each returned source sequence number against an independent oracle.
The original seven-row v1 fixture still runs separately in Verify.

| Contract | Evidence | Limits |
|---|---|---|
| Read, refresh, invalidate and freshness | Six extended trace consumers | Single local key and one-second resolution |
| Timeout, pending limits, coalescing and close | SDK-native tests | Cancellation mechanisms and errors differ |
| Planning and admission | Engine integration and client tests | JVM can plan in process, remote clients use HTTP |
| Eviction and tiers | Local capacity tests and JVM storage tests | Striped, adaptive and durable stores are JVM options |

A remote plan does not make local snapshots shared. Applications must isolate keys by
authorization scope and propagate invalidations to each host. Compare observable results,
not identical method names or failure types.

## Repeatable regression check

Use `bash study/sdk-audit.sh` and then
`python3 study/regression.py study/rc4-load.csv build/sdk-load.csv`.
A missing SDK, trial, invalid call count or inconsistent throughput fails the run.
Investigate a median throughput loss over 20% or p99 growth over 30% on an isolated
host with the same environment. These are local alert thresholds, not service
objectives. Test the gate with `python3 study/test_regression.py`.

The RC4 replay recorded 945,000 reads and 94,500 loads across 72 samples.
All 24 cells passed the screening thresholds against the earlier SDK study.
The host was shared, Kotlin included new diagnostics and the JVM code used the
unchanged RC1 implementation. Timing variation cannot be attributed to one patch.
