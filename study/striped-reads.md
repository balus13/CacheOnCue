# Concurrent JVM reads with striped storage

The optional [striped configuration](../docs/framework.md#concurrent-memory-reads-on-the-jvm) trades global LRU eviction for independent access to small LRU lists. Existing builders still select one global LRU. Each stripe can retain one extra key reference and one recent hit. There are two access-ordered maps per stripe. Allocation per hit excludes the retained cost of these structures.

## Results

With 16 stripes and 256 rotating keys, four readers achieved 1.96× the throughput of the 2.13.0 default. The single-reader ratio was 0.77×. For repeated reads of one key, the ratios were 1.04× with four readers and 1.06× with one. The 2.14.0 default is included to distinguish the effect of enabling stripes from changes between versions.

| Readers | Keys | JVM cache | Million hits/s ± JMH error | p50 ns | p95 ns | p99 ns | B/op |
| ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 2.13 default | 25.507 ± 2.052 | 60 | 61 | 70 | 0.014 |
| 1 | 1 | 2.14 default | 26.816 ± 2.857 | 60 | 61 | 70 | 0.013 |
| 1 | 1 | 2.14 striped | 27.036 ± 1.316 | 60 | 61 | 80 | 0.013 |
| 1 | 256 | 2.13 default | 16.472 ± 2.175 | 71 | 90 | 100 | 0.002 |
| 1 | 256 | 2.14 default | 19.500 ± 1.324 | 70 | 81 | 100 | 0.002 |
| 1 | 256 | 2.14 striped | 12.631 ± 1.170 | 90 | 110 | 130 | 0.003 |
| 4 | 1 | 2.13 default | 98.723 ± 10.218 | 60 | 71 | 80 | 0.004 |
| 4 | 1 | 2.14 default | 103.495 ± 7.298 | 60 | 70 | 80 | 0.003 |
| 4 | 1 | 2.14 striped | 102.513 ± 10.179 | 60 | 80 | 81 | 0.004 |
| 4 | 256 | 2.13 default | 8.103 ± 1.404 | 290 | 14768 | 61632 | 0.019 |
| 4 | 256 | 2.14 default | 7.874 ± 1.779 | 281 | 13280 | 54080 | 0.024 |
| 4 | 256 | 2.14 striped | 15.912 ± 4.047 | 240 | 892 | 2152 | 2.265 |

At four readers and 256 keys, sampled p99 fell from 61,632 ns to 2,152 ns. JVM allocation rose from 0.019 to 2.265 bytes per hit. The stripe can allocate a recent-entry holder when consecutive readers land on the same key. A single reader rotating through keys lost about 23% versus the prior version. Prefer the default for that workload.

These are aggregate throughput estimates from short runs on a shared virtual machine. Error is the default JMH 99.9% confidence half-width. Percentiles come from separate sampled runs. The GC profiler measures allocation during throughput runs. Treat small differences and overlapping intervals cautiously.

## Workload and limits

Each reader cycles through the same prebuilt string keys with a private cursor. The cache is shared and warm. Values contain 64 ASCII bytes, the TTL is ten minutes, the backing capacity is 1,024 and the hot capacity is 128. Both storage modes use the default system UTC clock with background refresh disabled. The benchmark measures JavaCache.get hits. It does not measure write contention, evictions, retained memory, network calls or an application's hit ratio.

Hash skew can concentrate traffic into one stripe and cause early eviction. Check source load and hit ratio on your own key distribution before enabling this mode. The per-stripe LRU tests cover uneven capacities, hash collisions, hot-tier eviction, invalidation and observer notification. A separate concurrency test pauses equality comparison inside one stripe and requires a read in another to complete.

## Reproduction

Use JDK 21 and a checkout containing the baseline commit. The existing runner starts Redis in Docker for the shared suite. The recorded runs used local build artifacts and native Redis on loopback. The cue benchmark does not connect to Redis.

```bash
export BENCHMARKS=cue
bash study/reads.sh shared c017feff1b4c525ac419cbbfd4e1d290396be66e
mkdir -p build/baseline build/striped
cp build/reads/shared-*.json build/baseline/
STRIPES=16 bash study/reads.sh shared
cp build/reads/shared-*.json build/striped/
bash study/reads.sh shared
python3 study/shared_results.py build/{baseline,striped,reads}/shared-*.json
```

The runner changes only the capacity call in a temporary copy of [SharedReads.java](SharedReads.java). JMH 1.37 on OpenJDK 21.0.13.1, AMD EPYC 9V74, 256 MiB fixed heap, two forks per configuration and mode, three 400 ms warmups and four 500 ms measurements per fork. The earlier [peer comparison](shared-reads.md) used a separate run.
