# Shared JVM reads in 2.13.0

Four readers repeatedly asking for the same key object reached 95.51 million hits/s combined, up from 11.53 million in 2.12.0. Sampled p99 fell from 44,096 to 80 ns. A single reader gained 25% on this workload.

Rotating through 256 keys still contends on the LRU lock. Throughput estimates fell 4.7% with one reader and 10.3% with four. The JMH error intervals overlap in both rotating cases. Treat the potential slowdown as a trade-off worth checking against your traffic. Four-reader p99 remained around 48 microseconds for rotating keys.

## What changed

After two consecutive successful lookups of the same key object, the runtime can reuse the most recent snapshot. A repeat hit cannot change either access order. It checks the system clock on every hit, compares age down to the nanosecond and confirms the same immutable entry is still visible after sampling time. Writes, invalidation, closure and other serialized lookups revoke the entry. A read overlapping a write can return the old value before revocation.

This requires exclusively owned MemoryStorage, the system UTC clock instance and disabled background refresh. Mutate the store only through the cache. Equal keys represented by different objects still use the synchronized path. The runtime retains at most one extra key reference and one current publication per cache. Repeated bursts can allocate new publications. The JVM baseline records a Kotlin compiler bridge for clearing the entry from a coroutine. SDK calls are unchanged.

## Measurements

| Threads | Keys | Implementation | Million hits/s ± JMH error | p50 ns | p95 ns | p99 ns | B/op | GC count |
| ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | CacheOnCue 2.12.0 | 20.741 ± 1.339 | 70 | 80 | 90 | 0.017 | 0 |
| 1 | 1 | CacheOnCue 2.13.0 | 25.926 ± 1.796 | 60 | 61 | 70 | 0.014 | 0 |
| 1 | 1 | Caffeine | 34.599 ± 2.239 | 50 | 51 | 60 | 0.010 | 0 |
| 1 | 1 | Guava | 17.981 ± 1.295 | 60 | 70 | 80 | 24.020 | 11 |
| 1 | 1 | Redis | 0.022 ± 0.004 | 33472 | 74624 | 165043 | 843.590 | 2 |
| 1 | 256 | CacheOnCue 2.12.0 | 19.151 ± 1.246 | 80 | 90 | 100 | 0.002 | 0 |
| 1 | 256 | CacheOnCue 2.13.0 | 18.257 ± 2.619 | 80 | 81 | 100 | 0.002 | 0 |
| 1 | 256 | Caffeine | 32.406 ± 3.208 | 50 | 60 | 61 | 0.001 | 0 |
| 1 | 256 | Guava | 16.564 ± 0.928 | 60 | 71 | 912 | 24.002 | 10 |
| 1 | 256 | Redis | 0.023 ± 0.002 | 37120 | 77312 | 167168 | 819.260 | 0 |
| 4 | 1 | CacheOnCue 2.12.0 | 11.533 ± 3.754 | 230 | 11664 | 44096 | 12.028 | 3 |
| 4 | 1 | CacheOnCue 2.13.0 | 95.505 ± 11.397 | 60 | 70 | 80 | 0.004 | 0 |
| 4 | 1 | Caffeine | 122.218 ± 11.288 | 60 | 70 | 71 | 0.003 | 0 |
| 4 | 1 | Guava | OOM | — | — | — | — | — |
| 4 | 1 | Redis | 0.067 ± 0.018 | 57088 | 102912 | 174592 | 778.137 | 1 |
| 4 | 256 | CacheOnCue 2.12.0 | 8.988 ± 1.743 | 220 | 15200 | 48000 | 0.005 | 0 |
| 4 | 256 | CacheOnCue 2.13.0 | 8.064 ± 1.848 | 340 | 11648 | 48640 | 0.015 | 0 |
| 4 | 256 | Caffeine | 116.092 ± 8.839 | 60 | 70 | 71 | 0.000 | 0 |
| 4 | 256 | Guava | 9.896 ± 7.748 | 210 | 1052 | 15696 | 24.005 | 7 |
| 4 | 256 | Redis | 0.069 ± 0.014 | 55040 | 99347 | 189440 | 825.617 | 1 |

Throughput and sampled latency use separate runs. Error is the JMH default 99.9% confidence half-width. The GC profiler measures JVM allocation per operation and collection counts during throughput measurements. Four-reader single-key allocation fell from 12.028 to 0.004 B/op in this run. Allocation can depend on JIT compilation and fork timing. Near-zero values include profiler noise. These numbers exclude retained heap measurements and Redis server allocations.

## Reproduction

Use JDK 21, Docker, Python 3 and a clean checkout with the baseline commit available. Save each run before reusing the output directory.

```bash
BENCHMARKS=cue bash study/reads.sh shared f9512a5cb272e62e18fde8b271ee4d56b51a2aff
mkdir -p build/baseline
cp build/reads/shared-*.json build/baseline/
bash study/reads.sh shared
mkdir -p build/comparison
cp build/reads/shared-*.json build/comparison/
BENCHMARKS=guava THREADS=1 bash study/reads.sh shared
python3 study/shared_results.py build/baseline/shared-*.json build/comparison/shared-*.json build/reads/shared-1.json
```

The runner uses the current [fixture](SharedReads.java) against both revisions. The recorded runs used local artifacts from each checkout, native Redis 7.4.2 on loopback and separate invocations for CacheOnCue and its peers. The script starts the same Redis version in Docker, which can change TCP latency.

- AMD EPYC 9V74 virtualized environment, OpenJDK 21.0.13.1, fixed 256 MiB heap, JMH 1.37, two forks, three 400 ms warmups and four 500 ms measurement iterations per fork and mode.
- Each thread cycles over the same prebuilt key objects using its own cursor. All threads share one warmed cache with a ten-minute TTL and 64-byte ASCII values. Local capacity is 1,024 with 128 hot entries for CacheOnCue. No background refresh, expiration, cache misses or source I/O are timed.
- JavaCache.get returns the value. Caffeine 3.2.0 and Guava 33.4.8-jre use getIfPresent. Redis uses synchronous GET over one shared Lettuce 6.5.5.RELEASE TCP connection. It includes serialization and transport. The stores have different eviction and freshness semantics.

These short microbenchmarks characterize hits in the JVM adapter. They do not estimate end-to-end application latency, forecasting accuracy or performance of other SDKs.

### Guava retry

The first four-thread Guava run exhausted the 256 MiB heap in LocalCache.Segment.recordRead while adding to ConcurrentLinkedQueue with one key. Incomplete scores were discarded. Caffeine and Redis were rerun separately. Use `BENCHMARKS=guava THREADS=4 bash study/reads.sh shared` in isolation. Set `HEAP=1024m` for a larger heap.

Isolated retries on one key also ran out of heap at 256 MiB and 1 GiB. The table marks this case as OOM. Run the rotating workload separately with `BENCHMARKS=guava THREADS=4 KEYS=256 bash study/reads.sh shared`. These failures describe this fixture and environment only.
