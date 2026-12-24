# CacheOnCue technical white paper

Private engineering review · 3.0.0-RC72

## When is a prepared snapshot worth its cost?

A service that needs several slow backends to render one account can move some of
that work away from the interactive request. This helps only when the user returns
while the result is usable. An unused preparation consumes source capacity. A
stale result can be more costly than a miss. Keep demand loading available and
measure all three outcomes before enabling a forecast.

The practical choice for a new workload is to record predictions in shadow mode,
compare against frequency and a simple logistic ranker, then allocate a small
source budget only if the expected savings justify it. In our independent replay,
both reference rankers beat the automatic policy on first-event hits.

## Two paths through the system

1. **Prepare.** At the start of the local month, compute a date and a return
   estimate from closed history. Rank candidates separately for each source.
   Clip the window to the month. A shortlist carries no capacity reservation.
   Enforce authorization, available source slots and duplicate suppression
   when dispatching. Recheck the revision before accepting a late result.
2. **Serve.** Authorize each read and scope keys to the tenant and resource.
   Accept a snapshot only within its freshness policy. The JVM storage adapter
   can check a Redis value against PostgreSQL metadata, recover a durable value
   on hot-tier loss and promote it. A miss may still need the origin. Keep a
   concurrency limit on this path even if scheduled preparation is paused.

The durable revision protects against competing changes recorded in the store.
An upstream correction still needs an invalidation signal or bounded expiration.
Reusing a metadata read can delay visibility of a remote change. Start with
reuse disabled whenever that delay would violate the read contract.

Kotlin and Java share a runtime. Python, TypeScript, C# and Go have local caches
and engine clients. The [common vectors](../conformance/cache.csv) describe the
overlap. JVM storage and forecasting options have a different scope. Go keeps its
[2.29.0 module](go.md) and /v2 import path.

## Admission under a fixed budget

Let q be the estimated chance of returning in the month times the conditional
chance of landing inside the selected window. Let B represent the benefit of a
useful preparation and C the cost of an unused one, in the same units. The
estimated net benefit is qB − (1 − q)C. A positive result requires q > C/(B+C).
For B = 2 and C = 1, a candidate with q = 0.4 clears the threshold, but can
still lose a slot to a higher score. Count actual invalidations and source
failures when translating offline scores to an operational budget.

The [cautious option](probability-prefetch.md) discounts conditional coverage
when observations are scarce. Over eight historical windows, switching from
default to cautious reduced preparations from 3,536 to 2,753 and hits from
2,251 to 1,771. It saved 303 unused loads at the cost of 480 hits. Matching
the smaller budgets gave the default 1,770 hits. We retained the default.

## Independent replay

The [Complete Journey experiment](../validation/README.md) held settings fixed
before scoring July through December 2017. The unit is a household's first
qualifying event in a month. The 12,018 demand events provide a reference
cost of 12,018 calls. Under this model each useful preparation replaces one
synchronous call. Each unused one adds a call.

| Policy | Preparations | Hits | Unused | Synchronous misses | Total calls |
| --- | ---: | ---: | ---: | ---: | ---: |
| Demand only | 0 | 0 | 0 | 12,018 | 12,018 |
| Automatic | 3,079 | 2,378 | 701 | 9,640 | 12,719 |
| Cautious | 3,079 | 2,378 | 701 | 9,640 | 12,719 |
| Frequency | 3,079 | 2,489 | 590 | 9,529 | 12,608 |
| Logistic | 3,079 | 2,594 | 485 | 9,424 | 12,503 |

Automatic moved 19.8% of first events off the synchronous path at a 5.8%
increase in total calls. At equal monthly budgets, logistic moved 216 more.
An exact two-sided sign-flip calculation over the six paired monthly differences
gave 0.0625 for each comparison of automatic with frequency and logistic.
Households recur across months. Treat these as descriptive results on one
retail dataset. Retail purchases are an imperfect proxy for account reads.
The model omits retries, eviction and corrections before demand.

## Runtime evidence

- [Common trace](../study/parity.sh) ran 2,048 operations with 1,250 loads per
  SDK. The [RC4 samples](../study/rc4-load.csv) covered four concurrency levels
  per SDK. No cell triggered the throughput or p99 regression screen. A shared
  host and three rotations limit precision.
- [Warm-hit measurements](../study/working-set.csv) at 1,024 keys gave median
  round p50 values of 95.5 ns for CacheOnCue, 80 ns for Caffeine and 100 ns
  for Guava. Redis took 26,089 ns including a loopback TCP request. These
  numbers exclude preparation and misses. Use end-to-end timing for capacity.
- The [retention trial](../study/README.md) passed a coarse 8 MiB drift guard
  across six runtimes. It cannot exclude slow leaks. The ten-minute Redis
  recovery test used preloaded snapshots. All 45,000 requests completed
  without a source call. A cold cache can behave differently.

## Reproduce and decide

From the repository root, use the toolchains in [the release guide](../RELEASE.md).
The first two commands check recorded data. The remaining commands rerun local
workloads and require the study dependencies.

```sh
python3 validation/paired.py validation/journey.txt
python3 study/regression.py study/sdk-load.csv study/rc4-load.csv
bash study/parity.sh
CHECK_HEAP=yes bash study/sdk-audit.sh
bash study/working-set.sh
```

For a [private pilot](../deploy/README.md), set per-source ceilings before
enabling preparation. Compare synchronous p99, origin calls, unused preparations
and stale responses against demand-only traffic. Pause dispatch on capacity
violations. On Redis loss monitor backing-store latency. Reject data whose
freshness cannot be established within the caller's contract. Keep a control
group through at least one full business cycle.

The [verification record](verification.md) identifies snapshot boundaries and
open checks. These measurements support a controlled pilot only.

## RC10 follow-up

The optional [calendar ranking](probability-prefetch.md) adjusts ordering within
the admitted set. On Journey it moved 119 additional first events off the
synchronous path at the same 3,079 preparations. Logistic still led by 97.
Across [ten evaluation windows](../validation/README.md), calendar ranking
increased hits from 4,940 to 5,129 at 7,102 preparations. Two workloads lost
hits. Retain the existing ordering by default and validate locally before opting in.

## RC12 follow-up

The optional [per-key method](probability-prefetch.md) uses how often that key
previously appeared within the proposed window. It changes only the ordering
of economically eligible keys. Across 66 months in eleven windows, 5,708 of
7,529 preparations were useful versus 5,413 under calendar ranking. This raised
the useful share from 71.90% to 75.81% and reduced unused preparations from
2,116 to 1,821. Those percentages use preparations as the denominator.
They do not estimate the share of all requests served from cache.

Most of the gain came from one retail dataset. The [comparison](../validation/README.md)
shows two regressions and a one-hit improvement on the newly evaluated period.
Retain a demand-only control and compare against the current policy on fresh
traffic before enabling this method.

## Validation and operational limits

The [78-month comparison](../validation/README.md) separates a ranking
change at fixed load from a smaller shortlist. Recent weighting changed
sign between panels. Avoid enabling it across all users without a local
replay. Estimating user benefit requires measured origin cost and demand
latency. A higher useful fraction alone can hide lost hits.

The [recovery procedure](../study/README.md) separates immutable warm
snapshots from active refresh. The durable check suppresses work already
superseded when the job begins. Concurrent writes still need a conditional
commit. The [monitoring fixture](../deploy/README.md) covers local telemetry.
A scheduled multi-host workload and uninterrupted day remain separate gates.
