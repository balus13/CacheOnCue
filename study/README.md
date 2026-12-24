# Load and JVM comparison

See the [six-SDK audit](sdk-audit.md) for concurrent reads, invalidation, latency and memory.

Run bash study/run.sh from a full checkout with JDK 21, npm, Node 22+, Go 1.22+, Python 3.11+, .NET 10 and GNU time. The script builds disposable copies of 1.5.1 and HEAD. It reuses the seven-row trace and four single-key scenarios from the SDK audit. Each JVM process discards two warmup batches per mode and measures seven more. The four runs use ABBA order.

LOAD rows give language, readers, source calls, elapsed nanoseconds and nearest-rank p50, p95 and p99 nanoseconds. Each reader owns one key, performs 500 sequential reads and invalidates before every tenth read starting at zero. Sources simulate 2 ms of service with native timers, capped at 16 loads. Results include runtime-specific scheduling costs. Java uses blocking threads. RSS is peak process memory in KiB across all four levels including the runtime. The harness checks all returned values and exact source-call counts. Use the three repetitions to identify variance. This is a closed-loop synthetic workload.

## Java comparison

Run bash study/compare.sh. The disposable checkout adds Caffeine 3.2.0 and Guava 33.4.8-jre to the consumer only. The fixed-clock JVM plans and admits one historical job. Each library gets the same admitted key. The benchmark replays independent synthetic copies with controlled overlap. It excludes forecasting and admission time. This measures the cost of applying a given prediction, not the predictor's accuracy. There is no live user data.

HIT rows show library, rotation and total nanoseconds for 100000 warm calls. POLICY rows show library, rotation, overlap percentage (-1 means demand only), hits, total source calls, summed demand latency, p50, p95 and p99 in ns. Each scenario has 100 first visits, with one speculative call per trial when enabled. Source service uses a 2 ms sleep. Cache sizes are 1024 with 60 s TTL. Three rotations alternate library order. Compare first-visit latency and total traffic together. This deliberately unconstrained sensitivity test does not implement the production traffic guard across trials.

### Recovery on a shared key

Run `SHARED_TEST=yes bash study/sdk-audit.sh` on Linux. A failed first read is
retried by 128 readers. Nineteen invalidations each precede another 128 reads.
Require the expected generation for every response and exactly 21 source calls,
including the error. Each driver has a 90-second limit. Scheduling can allow some
readers to arrive after completion. This is a correctness check, not a latency test.

### Wide concurrency

Run `WIDE=yes TRIALS=3 bash study/sdk-audit.sh` on JDK 21. Results go to
build/wide. Each SDK visits 128, 256, 512 and 1024 readers with 16 source slots.
Each trial requires exactly 960,000 reads and 96,000 source calls per SDK.
Java uses virtual threads for these levels. Do not combine this with the
platform-thread baseline. The CSV checkpoint is refreshed for each invocation.
Timing includes queueing and runtime overhead.

The [single wide trial](wide.csv) was run on a shared host using JDK 21 and the
unchanged JVM implementation from 2.20.1. An earlier Kotlin attempt failed the
exact source-call check at 512 workers. Its cause is unresolved. A complete retry
passed with 5,760,000 reads and 576,000 source calls. Do not use these numbers for
capacity commitments. Zero .NET timings are below timer resolution.

For a separate Spring, PostgreSQL and Redis recovery test, build the Spring demo
as in Verify and run `export CACHEONCUE_SOAK_CYCLES=720`, then
`python3 integration/probe.py --soak && python3 integration/verify_soak.py`.
Each mode uses 720 cycles of six ten-second windows. This yields 24 hours of
offered traffic plus setup and recovery overhead. The default remains ten minutes.
The isolated probe sets refresh and maximum age to 96 hours. Verify real
background replacement separately with `python3 integration/probe.py --refresh`.
Keep build/stack.csv on the test host. An interrupted run is incomplete.

### Retention smoke test

Run `CHECK_HEAP=yes bash study/sdk-audit.sh`. Each SDK loads 6,144 distinct
16 KiB values at capacity 32, invalidates every fourth key and requests collection
after each 1,024-key batch. The guard compares the median of batches 5 and 6
against batches 2 and 3, allowing 8 MiB growth. It catches large retention,
not slow leaks. Collection is advisory on the JVM. Python tracks traced
allocations, Node includes array buffers and other drivers report managed heap.
Compare within a runtime only. The local trial used RC1 JVM binaries with
unchanged runtime sources. Values below are bytes after each collection.

```text
CSharp 619448 632704 624480 624480 624480 624480 drift -4112.0
Go 841184 841824 848432 849520 851904 851168 drift 6408.0
Java 6671088 6175952 6176576 6177384 6180152 6182144 drift 4884.0
Kotlin 7051960 6294168 6251472 6225464 6330288 6198272 drift -8540.0
Python 536923 542781 544320 545781 547508 548732 drift 4569.5
TypeScript 7878043 7920483 7921027 7921187 7940387 7951363 drift 25120.0
```

### Working set comparison

Use `bash study/working-set.sh` with JDK 21, Gradle dependencies and redis-server
on Linux. [Recorded samples](working-set.csv) rotate four readers, preload each
key, discard 2,048 operations and time 4,096 per cell. Keys cycle in a fixed
permutation. No source call is allowed after preload. These are single-client
warm hits under a ten-minute TTL. Redis includes a blocking loopback TCP round
trip and ASCII protocol parsing. It offers shared process access and is not
an in-process replacement. The other three use local memory. No prediction
or cache fill cost is included. The recorded run used local RC1 JVM libraries,
Caffeine 3.2.0 and Guava 33.4.8-jre. Median per-round p50 in nanoseconds follows.

| Reader | 1 key | 64 keys | 512 keys | 1,024 keys |
|---|---:|---:|---:|---:|
| CacheOnCue | 255.5 | 90.0 | 85.5 | 95.5 |
| Caffeine | 105.0 | 65.0 | 75.0 | 80.0 |
| Guava | 150.5 | 120.0 | 75.5 | 100.0 |
| RedisTCP | 19619.5 | 25292.0 | 23580.0 | 26089.0 |

### Refreshes during Redis outages

Install the Spring demo and provision the isolated PostgreSQL and Redis test
binaries as in Verify. From the repository root run the commands below.

```sh
export CACHEONCUE_REFRESH_CYCLES=32
python3 integration/probe.py --refresh-load
python3 integration/verify_refresh.py
```

Each cycle offers 600 reads at 60 requests per second in each of three
consecutive phases, with Redis online, offline and restarted. The default
is one cycle. Thirty-two cycles offer 57,600 reads over sixteen minutes
plus setup overhead. Revision reuse is off. Background refresh is set to
three seconds in the child application. Check the process exit status in
addition to the CSV validator. Only the live process has individual read
timestamps, failure counters and the complete source-call guard.

A read cannot return a revision below one already observed by a request
that completed before it began. Overlapping requests may complete out of
order. Each interval requires revision progress, one hit per read, no
conflicts, no database or background failures, and no hot hits while Redis
is unavailable. A cold hot tier may need one or more durable reads on restart.
The CSV contains only aggregates. A partial file must fail verification.

The RC12 stable-snapshot driver records the origin counter and expected
value once per child process, after the intentional management checks.
It compares all subsequent measured reads against that value across
rate changes, Redis outages and restarts. Any source call between
intervals fails the next interval before traffic is submitted. Older
runs reset their reference value for each interval.

See the [RC12 aggregate intervals](../verification/refresh-rc12.csv).
To verify the recorded run from the repository root, use
`CACHEONCUE_REFRESH_CYCLES=32 python3 integration/verify_refresh.py verification/refresh-rc12.csv`.

### Uninterrupted recovery trial

Run `python3 integration/soak.py` on a dedicated host with a fresh demo
installation for a full day of measured traffic plus setup and transitions.
The default is 720 cycles per mode. Set CACHEONCUE_SOAK_CYCLES=1 for a smoke
test. Preserve build/stack.csv and build/soak.status. Only a verified marker
and a matching full log demonstrate completion. A started marker alone can
survive a killed worker. Never concatenate partial trials. The wrapper refuses
to overwrite evidence. Use a separate checkout for concurrent probes.

Dispatch measures lateness at submission, worker measures executor wait and
HTTP measures time in the request. Each p99 is computed separately, so
percentiles cannot be summed. The original scheduled and queue columns stay
comparable with earlier runs. HTTP includes local scheduling and transport.

### SDK boundary parity

Run `bash study/parity.sh` from a committed checkout. With cached
Gradle dependencies use OFFLINE=yes. Each SDK must follow the original
2,048-operation trace and another 2,048 operations in repeated blocks
covering exact expiry, a one-second overrun, backward time, explicit refresh
and invalidation at an unchanged timestamp. Each expected generation is
checked, with 1,250 and 1,024 loads respectively. These are deterministic
single-key semantics, independent of throughput.

## RC23 trial analysis

From the newer checkout run `python3 integration/analyze_trial.py "$HOME/CacheOnCue-RC22.example"`
with the actual trial directory. The JSON report includes progress, source calls,
timeouts and the worst interval p99 per phase. Exit 2 means incomplete, including
an interrupted run whose marker still says started. It does not imply liveness.
Exit 1 indicates a failure or inconsistent evidence. Exit 0 requires a complete
snapshot accepted by the recovery validator. For the Mac launcher the checksum and
mode must also agree. Only 720 cycles per mode count as the day trial.

## RC29 latency attribution

Each interval records the slowest 1% of requests by elapsed time from
scheduled dispatch to HTTP completion, rounded up to a whole request.
For these same requests, sum dispatch lateness, worker queue time and
HTTP duration in nanoseconds. The analyzer reports each component as
a share of total elapsed time for the sampled requests across intervals.
This is neither a global percentile nor server-only time. Never add
independently calculated p99 values. Old CSVs lack the paired evidence,
so their attribution is null. A partial or inconsistent schema fails.
The scheduler skips a zero-duration sleep when already behind schedule.
No scheduled read is dropped and all original timeouts remain in force.

## RC33 clock control

Run InventoryKt with LOAD_TEST=yes and WIDE=yes. Run once with FIXED_CLOCK=yes
and once without it. Each key has one worker, 500 reads and 50 invalidations.
A changed verification time between invalidations reports the previous
timestamp, sampled time and new timestamp. Counts catch duplicate loads even
when a fixed clock cannot distinguish writes. A fixed clock also disables
the runtime's system-clock fast path, so do not compare timings as clock costs.

Both runs with a 256 MiB Java heap cap and four active processors passed at
128, 256, 512 and 1024 workers. Each recorded 960,000 reads and 96,000
source calls. The core and API used the unchanged RC32 binaries. This
bounds the heap for the trial, not total process memory. The old count
discrepancy did not recur and its cause remains unknown.

## RC34 timing

Timing.kt exercises activityCenter on 25 dates with 3,000 synthetic outcomes.
Use JDK 21, two active processors and a fixed 96 MiB heap. Run baseline,
candidate, candidate, baseline in fresh JVMs. Each reports three samples of
100,000 calls after four warmups. Columns are checksum, p95 ns, p99 ns and
allocated bytes per call. The baseline used the unchanged RC31 predictor.
Median sample p95 went from 330 to 256 ns and p99 from 460.5 to 315.5 ns.
Both allocated 20 bytes per call and produced checksum 1,764,000.
These are local microbenchmarks, not HTTP latencies or capacity estimates.

RC37 uses rolling scores on all ranges. With JVM assertions enabled, each
choice and score is checked against the original comparator. This retains
the compiler-generated classes without allocating comparators in the normal
path. Benchmark with assertions disabled and validate replay with -ea.

## RC37 clock and GC controls

Run `bash build.sh setup`, `bash gradlew assemble` and then
`bash study/profile-timing.sh` on JDK 21. ClockControl checks a read at
exactly 60 seconds, one nanosecond beyond expiry, a backward clock step,
a repeat read and invalidation against exact loader counts.

Each GC_SAMPLE row records round, collection count delta, compilation time
delta in ms, p95, p99 and maximum in ns, and allocated bytes per call.
Four fresh G1 processes each discard four rounds and measure 40 rounds of
100,000 calls. Results from one local run follow.

| Heap MiB | Collection observed | Rounds | Median p99 ns | Highest p99 ns | Median maximum ns |
| --- | --- | ---: | ---: | ---: | ---: |
| 16 | No | 55 | 270 | 1632 | 167158 |
| 16 | Yes | 25 | 270 | 2273 | 921515 |
| 96 | No | 77 | 300 | 671 | 197052 |
| 96 | Yes | 3 | 291 | 431 | 931170 |

Every round allocated 20 bytes per call and matched the expected checksum.
Collections coincided with higher median maxima. Slow p99 rounds also
occurred without a collection. Compilation time advanced in 48 rounds.
These counters cannot attribute an individual delay to GC or JIT.

For each RC33 clock mode we ran 2.20.0, RC37, RC37, 2.20.0 in separate
JVMs using the same InventoryKt and Kotlin runtime. Core and API source
files were identical. All 32 worker levels combined yielded 7,680,000
reads and 768,000 source calls. At 1024 workers, system-clock p99 ranged
from 157.3 to 178.0 ms on 2.20.0 and 160.1 to 169.3 ms on RC37.
Other builds shared the host. These overlapping samples establish no
speedup. The historical count discrepancy remains unexplained.
