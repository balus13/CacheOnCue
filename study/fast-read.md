# Blocking Java read cost

On one local Linux x86-64 environment (AMD EPYC 9V74, OpenJDK 21.0.13.1, Kotlin 2.1.21, coroutines 1.8.0), a warm lookup through JavaCache.get took about one third as long after the change. This is a local microbenchmark. It cannot predict response times or cache hit rates in an application.

| Fixture | Code | Mean ns/op | JMH error ns/op | B/op |
|---|---|---:|---:|---:|
| CacheBench.hit (Integer) | 2.6.0 | 155.678 | 24.426 | 224.025 |
| CacheBench.hit (Integer) | Candidate | 47.814 | 2.018 | 0.007 |
| Reads.cue (64 ASCII bytes) | 2.6.0 | 161.894 | 11.256 | 236.024 |
| Reads.cue (64 ASCII bytes) | Candidate | 50.374 | 3.031 | 0.007 |

The baseline is 5080d042bff28e145f2d5d817567d9c707f6005d. The candidate uses the runtime and Java bridge from aea149385a45479cdcbc507f09530b27147f11f3. Both builds used the same local Kotlin compiler, Java VM and dependency jars. Only the core and facade jars were swapped. The Integer run measured the baseline first and the String run measured the candidate first.

For a repeat, build each revision independently and use [profile.sh](profile.sh) and [reads.sh](reads.sh). The local run selected only profile.CacheBench.hit and profile.Reads.cue from the original JMH 1.37 fixtures. Each used a single thread, one warm key, no background refresh, two forks, four one-second warmups, five one-second samples per fork and the GC profiler. No Redis or registry is required for the selected operations. Near-zero allocation reflects measurement resolution and JVM optimization. No guarantee is made about other VMs, storage backends, misses or concurrent access.

## Implementation

RuntimeCache shares lookup, freshness, admission and background refresh logic between suspending and blocking callers. The blocking adapter enters runBlocking only to await a pending load, after releasing the cache lock. Wrapped caches without BlockingReader retain their own get and read implementations. Already-interrupted threads use the existing coroutine bridge. The JavaCache public methods and engine protocol are unchanged. BlockingReader is an additive JVM interface.

The local JUnit suite covered API, core and Java bridge tests, including the exact age boundary, clock rollback, invalidation, a wrapped custom get and a warm read during an asynchronous refresh. Full CI and private archive verification are separate checks.
