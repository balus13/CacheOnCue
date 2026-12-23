# Allocation on repeated replacement

The striped store allocates its backing map on first write. Removing the last key releases the map. Replacing a resident key reuses its list node, detaches it from both orders and publishes an immutable snapshot through a volatile reference. The key in a node is fixed for its lifetime. Invalidation removes the node. A later load creates a new one.

A regression test runs four readers against 10,000 replacements. It checks snapshot timestamps against values, monotonicity per reader, invalidation, reinsertion and hot-to-backing changes.

## Single-threaded direct storage test

| Version | Replacement ns/op ± JMH error | Allocation B/op | GC events |
| --- | ---: | ---: | ---: |
| 2.17.0 | 43.75 ± 9.92 | 40.001 | 23 |
| 2.18.0 | 35.65 ± 5.95 | 0.000 | 0 |

Use `bash study/reads.sh costs` on each revision. The [replacement fixture](StripeCosts.java) rotates over 256 prebuilt keys with a prebuilt snapshot, 1,024 backing slots, 128 hot slots and 16 stripes. JMH 1.37, JDK 21, 256 MiB fixed heap, GC profiler, two forks with three 400 ms warmups and four 500 ms measurements each. Only replacement was selected locally. The candidate storage class was compiled separately against the same API before running the full build.

Allocation includes profiler noise and excludes creation of new payloads and timestamps. These observations do not measure live heap size, GC pause percentiles or new-key churn. Removing and immediately reloading a stripe's only key allocates a new index.
