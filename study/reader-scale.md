# Sizing shared memory for parallel readers

The optional reader-based factory targets four stripes per reader, caps the result at 128, limits it by the nonzero hot capacity and reserves space for at least 16 backing entries per stripe when possible. Round down to a power of two with a minimum of one. The estimate never limits active readers. The number of stripes stays fixed to avoid remapping live entries.

For a backing capacity of 4,096 with 512 hot slots the factory selects 32, 64 and 128 stripes for 8, 16 and 32 readers. Each stripe has its own LRU and capacity. Hash skew may cause early evictions. Keep the original global LRU or an explicit stripe count if those match the workload better.

| Readers | Stripes | Million hits/s ± JMH error | Bytes/op |
| ---: | ---: | ---: | ---: |
| 8 | 16 | 33.74 ± 11.62 | 0.010 |
| 8 | 32 | 35.46 ± 5.94 | 0.010 |
| 16 | 16 | 29.49 ± 8.54 | 0.014 |
| 16 | 64 | 31.80 ± 6.92 | 0.012 |
| 32 | 16 | 22.63 ± 5.94 | 0.020 |
| 32 | 128 | 24.50 ± 6.24 | 0.016 |

Run `bash study/reads.sh scale` on JDK 21. The [JMH fixture](ReaderScale.java) uses one Java cache per trial, 1,024 prebuilt integer keys, staggered cursors and a fixed 256 MiB heap. Each worker cycles through every key. A trial fails on any load after warmup population. The two forks each use two 400 ms warmup iterations and four 500 ms measurements with the GC profiler. Numbers are aggregate throughput with the default 99.9% confidence half-widths.

This is a balanced, read-only workload on a shared virtual machine. High thread counts can oversubscribe the available CPUs. Results do not establish a universal optimum or scaling efficiency on dedicated cores. Measure hit rate under skew before increasing stripe count.
