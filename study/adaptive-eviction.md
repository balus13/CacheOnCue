# Adaptive eviction

Use `storage = AdaptiveMemoryStorage(1024, 128)` in a Kotlin cache configuration or `.adaptiveCapacity(1024, 128)` on the Java builder. The cache runtime serializes access to this store. Do not share it across runtimes or call it concurrently outside the cache. It replaces any earlier memory-store selection. The default global LRU and optional striped store are unchanged.

New writes enter a recent queue. Reading a resident key moves it to the reused queue. Each queue evicts in LRU order. The initial recent target is half the backing capacity. At capacity the recent queue supplies the victim if it exceeds the target or if the reused queue is empty. On a tie a returning reused key also prefers eviction from the recent queue.

The store remembers up to one backing capacity of evicted keys with their former queue, never their values. A write for a remembered key goes directly to the reused queue. A return from the recent queue raises the recent target by one. A return from the reused queue lowers it by one. The target stays between zero and capacity. Rewriting a resident does not fabricate a reuse signal. Explicit invalidation also removes history for that key.

Keep keys immutable and scoped to one authorization domain. An evicted identifier can remain until invalidation, another write, history overflow or disposal. Do not select this mode where retaining identifiers after eviction is prohibited. Snapshot freshness and eligibility remain runtime decisions. Storage reads, including observation and stale checks, affect recency. The hot tier has an independent capacity and only hot writes promote entries into it.

## Deterministic source calls per 100,000 lookups

| Trace | Global LRU | Adaptive | Change in calls |
| --- | ---: | ---: | ---: |
| scan | 87488 | 74992 | -12496 |
| shift | 13694 | 16190 | +2496 |
| uniform | 50033 | 50024 | -9 |

The [fixture](Eviction.java) uses 64 backing slots, 16 hot slots and seed 219. The scan trace alternates 32 accesses to 16 recurring keys with 96 unique keys. The shift trace changes its 72-key working set (a random draw from 0 to 99 modulo 72) every 1,000 requests. The uniform trace samples 128 keys. Every miss loads once. Lower counts are better. These synthetic tests isolate replacement, without timing, TTL or predictive prefetch. The adaptive store reduced calls during scans but increased them after shifts. The uniform difference was negligible. Compare against LRU before rollout, especially where the active set changes abruptly.

Compile the fixture with JDK 17 or later and the core, API and Kotlin standard library JARs on the classpath. Run `java -cp "$CP:." Eviction` from the directory containing the compiled class.
