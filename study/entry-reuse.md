# JVM striped entry reuse in 2.15.0

[Striped storage](../docs/framework.md#concurrent-memory-reads-on-the-jvm) now keeps a single access-ordered backing map in each stripe. A resident entry holds its immutable snapshot and links for the hot LRU. A repeat hit can publish the existing entry instead of allocating a new holder. Replacements create a fresh entry and revoke the old publication. Readers outside the monitor only inspect immutable fields.

The default implementation still uses global LRU. The stripe budgets, expiration rules and load coordination are unchanged. Each backing entry now carries links even when cold. Diagnostic tier inspection checks backing membership and scans up to one stripe's hot capacity without changing access order. Avoid frequent inspection of large stripes. Allocation rates below exclude retained heap size.

## Findings

For 256 rotating keys with 16 stripes, throughput increased from 12.806 to 15.400 million hits/s with one reader and from 15.669 to 17.569 million with four. The uncertainty intervals overlap, particularly with four readers. Repeat on your workload before relying on a throughput gain. Four-reader sampled p99 fell from 2,544 to 1,612 ns. Allocation fell from 1.899 to 0.024 B/op in that case. The smaller single-reader estimates went from 0.003 to 0.022 B/op. These profiler readings include JVM overhead.

In 2.15.0 the default still led for one rotating reader (18.84 vs 15.40 million hits/s). With four rotating readers the striped mode measured 17.57 vs 9.16 million hits/s. The default implementation is identical in both revisions. Its variation illustrates run-to-run noise.

Single-threaded replacement took about half the time and allocated 32 instead of 40 bytes per operation. Inspection rose from 11.5 to 16.9 ns with eight hot slots per stripe. Large hot lists can cost more to inspect.

## Shared Java cache hits

| Readers | Keys | Mode | Version | Million hits/s ± JMH error | p50 ns | p95 ns | p99 ns | B/op |
| ---: | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | default | 2.14 | 26.725 ± 3.072 | 60 | 61 | 70 | 0.013 |
| 1 | 1 | default | 2.15 | 25.965 ± 2.267 | 60 | 61 | 70 | 0.014 |
| 1 | 1 | stripe | 2.14 | 23.562 ± 2.339 | 60 | 80 | 81 | 0.015 |
| 1 | 1 | stripe | 2.15 | 25.002 ± 2.936 | 60 | 61 | 71 | 0.014 |
| 1 | 256 | default | 2.14 | 17.719 ± 2.725 | 70 | 81 | 100 | 0.002 |
| 1 | 256 | default | 2.15 | 18.839 ± 2.260 | 70 | 81 | 90 | 0.002 |
| 1 | 256 | stripe | 2.14 | 12.806 ± 0.912 | 90 | 110 | 130 | 0.003 |
| 1 | 256 | stripe | 2.15 | 15.400 ± 1.789 | 80 | 91 | 120 | 0.022 |
| 4 | 1 | default | 2.14 | 99.615 ± 11.618 | 60 | 80 | 81 | 0.004 |
| 4 | 1 | default | 2.15 | 106.520 ± 5.848 | 60 | 80 | 81 | 0.003 |
| 4 | 1 | stripe | 2.14 | 86.956 ± 5.368 | 60 | 80 | 81 | 0.004 |
| 4 | 1 | stripe | 2.15 | 90.649 ± 11.062 | 60 | 80 | 81 | 0.004 |
| 4 | 256 | default | 2.14 | 8.595 ± 0.985 | 320 | 12400 | 43200 | 0.011 |
| 4 | 256 | default | 2.15 | 9.156 ± 1.991 | 371 | 13040 | 46528 | 0.012 |
| 4 | 256 | stripe | 2.14 | 15.669 ± 1.708 | 241 | 862 | 2544 | 1.899 |
| 4 | 256 | stripe | 2.15 | 17.569 ± 6.823 | 250 | 902 | 1612 | 0.024 |

## Direct storage operations

| Operation | Version | ns/op ± JMH error | B/op |
| --- | --- | ---: | ---: |
| inspect | 2.14 | 11.50 ± 0.92 | 0.0 |
| inspect | 2.15 | 16.94 ± 0.91 | 0.0 |
| replace | 2.14 | 69.74 ± 19.64 | 40.001 |
| replace | 2.15 | 35.76 ± 2.39 | 32.0 |

The [cost fixture](StripeCosts.java) rotates through 256 resident integer keys on one thread. Inspection queries the tier with half of the entries hot. Replacement writes a prebuilt snapshot into the hot tier and includes hot eviction. It excludes the runtime, source and snapshot construction.

## Reproduction

Run from a checkout containing both revisions. Preserve each JSON result before the next run. Docker is used by the shared runner for its optional Redis peer. Only the Java cache was selected here. Local runs used the same JMH launch options with locally built JVM artifacts and omitted the unused Redis process.

```bash
for rev in ec4a89dc88ca4e84b08e8be83ef4c604780b533f HEAD; do
    mkdir -p "build/$rev"/{default,stripe}
    BENCHMARKS=cue bash study/reads.sh shared "$rev"
    cp build/reads/shared-*.json "build/$rev/default/"
    BENCHMARKS=cue STRIPES=16 bash study/reads.sh shared "$rev"
    cp build/reads/shared-*.json "build/$rev/stripe/"
    bash study/reads.sh costs "$rev"
    cp build/reads/costs.json "build/$rev/"
done
```

JMH 1.37 on JDK 21, 256 MiB fixed heap, two forks, three 400 ms warmups and four 500 ms measurements per mode and fork. Error is the default JMH 99.9% confidence half-width. The GC profiler measures allocation per operation. [SharedReads](SharedReads.java) uses a warmed 1,024-entry cache with 128 hot slots, 64-byte ASCII values, ten-minute TTL, no background refresh and prebuilt key objects. Each reader has its own cursor. Latency is sampled separately from aggregate throughput. Short runs on a virtual machine can vary. These tests do not predict production hit rates or miss costs.
