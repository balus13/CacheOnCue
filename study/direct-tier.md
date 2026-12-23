# Direct tier lookup

The striped store uses a hash table with independent links for backing and hot order. A tier query reads the entry flag without walking the hot list or touching either order. Expected lookup cost is constant for well distributed hashes. Key hashing and collisions can still affect latency. The global default is unchanged.

| Single reader, ns/op | 2.15.0 | 2.16.0 |
| --- | ---: | ---: |
| cue | 65.69 ± 9.63 | 66.37 ± 9.68 |
| inspect | 17.19 ± 1.94 | 11.45 ± 1.27 |
| replace | 39.61 ± 7.27 | 38.42 ± 1.74 |

JMH 1.37 on Temurin 21, fixed 256 MiB heap, one thread, two forks, three 400 ms warmups and four 500 ms measurements per fork with the GC profiler. Errors show JMH 99.9% confidence half-widths. The shared read rotates 256 keys with 16 stripes. Inspection and replacement exercise storage directly with prebuilt snapshots and eight hot slots per stripe. Compare the same modes on the same machine. These short runs cannot establish a general speedup for reads.

Use the [cost fixture](StripeCosts.java) and [read fixture](SharedReads.java) with the 2.15.0 and 2.16.0 core JARs. Keep the Java adapter fixed, set stripedCapacity(1024, 128, 16) and select average time with `-bm avgt -t 1 -p keys=256`. The [earlier study](entry-reuse.md) describes the workload. A regression test also counts comparisons against unrelated hot entries and verifies the next backing and hot evictions.
