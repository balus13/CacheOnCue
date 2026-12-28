# Six SDKs under concurrent invalidation

Run `bash study/sdk-audit.sh` on Linux from a committed checkout. The script builds HEAD in a temporary directory, using a local Maven repository and a local NuGet feed. It writes new samples and a summary into build/. The [recorded samples](sdk-load.csv) contain all 72 observations. The reference run used Temurin 21.0.13.1, Python 3.12.16, Go 1.24.6, Node 24.24.0 and .NET SDK 10.0.405.

Each worker owns a different key and performs 500 sequential reads, invalidating before reads 0, 10, 20 and so on. Source calls simulate 2 ms of work with native timers. Up to 16 loads can run concurrently. The drivers check values and call counts. All six SDKs passed across 945,000 reads with exactly 94,500 source calls. This checks the common read and invalidation behavior. It does not establish API parity, same-key coalescing or forecast accuracy.

Three rounds rotate SDK order by two positions per round. Each process visits 1, 8, 32 and 64 workers in order without a separate warmup. The table gives medians of three per-process results, including medians of nearest-rank latency percentiles. Timings include invalidation and scheduling. Linux peak RSS covers all four levels in each process, including the runtime. The repeated memory figure cannot show incremental memory per worker. The CSharp rows refer to the .NET SDK.

The .NET driver converts elapsed time to TimeSpan in 100 ns ticks. The third 64-worker trial reported zero for p50. The raw file retains this observation. Treat sub-tick samples as below timer resolution. The three-trial median is one tick. Avoid ranking very short hit paths using these p50 figures.

| SDK | Workers | Reads/s | p50 µs | p95 ms | p99 ms | Peak MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Kotlin | 1 | 3267 | 2.13 | 2.51 | 3.12 | 96.5 |
| Java | 1 | 3070 | 0.92 | 2.45 | 2.62 | 115.2 |
| Python | 1 | 4552 | 0.48 | 2.16 | 2.20 | 18.4 |
| Go | 1 | 4343 | 0.11 | 2.19 | 2.30 | 9.2 |
| TypeScript | 1 | 4540 | 0.54 | 2.15 | 2.24 | 50.2 |
| CSharp | 1 | 2221 | 0.20 | 4.30 | 5.41 | 37.9 |
| Kotlin | 8 | 28567 | 0.67 | 2.37 | 3.44 | 96.5 |
| Java | 8 | 29080 | 0.24 | 2.37 | 2.86 | 115.2 |
| Python | 8 | 32819 | 0.45 | 2.38 | 2.54 | 18.4 |
| Go | 8 | 34252 | 0.12 | 2.24 | 2.68 | 9.2 |
| TypeScript | 8 | 35181 | 0.28 | 2.29 | 2.51 | 50.2 |
| CSharp | 8 | 19306 | 0.20 | 4.35 | 5.12 | 37.9 |
| Kotlin | 32 | 57712 | 0.23 | 4.77 | 7.30 | 96.5 |
| Java | 32 | 67917 | 0.16 | 4.34 | 4.89 | 115.2 |
| Python | 32 | 57699 | 0.45 | 5.35 | 5.81 | 18.4 |
| Go | 32 | 69065 | 0.13 | 4.58 | 4.80 | 9.2 |
| TypeScript | 32 | 70531 | 0.25 | 4.59 | 5.10 | 50.2 |
| CSharp | 32 | 39154 | 0.20 | 8.56 | 9.19 | 37.9 |
| Kotlin | 64 | 62135 | 0.12 | 8.90 | 10.92 | 96.5 |
| Java | 64 | 70850 | 0.13 | 8.61 | 9.48 | 115.2 |
| Python | 64 | 50961 | 0.47 | 11.26 | 14.85 | 18.4 |
| Go | 64 | 66379 | 0.13 | 9.36 | 10.40 | 9.2 |
| TypeScript | 64 | 71046 | 0.23 | 8.94 | 9.80 | 50.2 |
| CSharp | 64 | 39859 | 0.10 | 15.56 | 17.37 | 37.9 |

## Interpreting the load curve

At 64 workers TypeScript and Java differed by less than 0.3% in median throughput. Go used the least peak process memory. Going from 32 to 64 workers increased p99 for every SDK and reduced median throughput for Python and Go. Measure at 32 before increasing concurrency. The .NET run already showed a p95 above 4 ms with a single worker. Profile timer and scheduler costs separately before attributing that gap to cache logic.

At 64 workers the source limit allows only a quarter of the workers to load at once. A 2 ms service time and a 10% miss rate imply an idealized ceiling near 80,000 reads per second. Timer resolution, scheduling and queueing affect both throughput and tail latency. Java uses blocking threads while the other drivers use coroutines, goroutines or asynchronous tasks. The JVM drivers use default storage. This experiment does not isolate the optional striped or adaptive policies.

| SDK | 64 vs 8 workers, reads/s ratio | 64 workers, min–max reads/s |
| --- | ---: | ---: |
| Kotlin | 2.18× | 41194–67588 |
| Java | 2.44× | 68927–73944 |
| Python | 1.55× | 43734–60774 |
| Go | 1.94× | 65557–68025 |
| TypeScript | 2.02× | 60074–72041 |
| CSharp | 2.06× | 39785–39867 |

Use these ranges for local comparisons. Three runs on one shared host are insufficient for a universal ranking or production capacity planning.

## Pre-release repeat on 6ed76e8

The six SDKs passed the shared-key test with 128 readers per round and 21
source attempts, including the initial failure. The extended retention run
used six batches of 8,192 keys per SDK. The largest positive change between
the early and late medians was 19,248 bytes (Go). All six changes stayed
below the 8 MiB per-runtime threshold. These measurements describe a
bounded synthetic run. They do not rule out growth under other workloads.

```bash
SHARED_TEST=yes bash study/sdk-audit.sh
CHECK_HEAP=yes EXTENDED_HEAP=yes bash study/sdk-audit.sh
```
