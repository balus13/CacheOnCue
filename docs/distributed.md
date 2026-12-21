# Distributed monthly replay

Use the optional PostgreSQL path when several application instances contribute observations to one budget. The existing [in-memory recorder](automatic.md) remains available. A distributed cycle consumes a durable feed with stable event IDs. The application forwards original source changes and read attempts, including retries with the original ID. It must not send a separate OPEN marker. The first read of a key across all writers becomes its single opening.

## Deploy and recover

1. Freeze one CycleLayout per namespace, source, local month and zone. Use stable logical writer IDs that a replacement process can reclaim. Set revision to an immutable identifier for the forecast snapshot, routing and model version. All nodes must supply the same options and frozen requests. A matching revision cannot verify the contents of a callback.
2. Run DistributedCycle.initialize with migration privileges once before starting workers. It checks the stored configuration and safely reopens the cycle. Set JDBC timeouts and keep auto-commit enabled on borrowed connections. Disable PostgreSQL batch rewriting and require per-row update counts. Use separate namespaces for independent experiments. Never run both automatic and distributed decision writers against the same profile key.
3. Call append on a blocking IO executor with 1 to 10,000 events per batch. Assign a stable UUID before delivery. A retry with the same UUID and payload is accepted while the writer is open. A different key, instant or event type under the same ID rejects the whole batch. Deduplication is local to one cycle. Supply only opaque keys, never customer payloads.
4. After local month end, confirm the event feed and drain pending retries before calling closeWriter for each logical writer. Closing waits for in-flight appends. A closed writer cannot accept late events. Missing confirmations block processing. A host can retry an interrupted writer before sealing. A bad sealed feed requires a separate corrected namespace.
5. Start runWorker on each evaluation process with a trusted clock and a callback returning one shard's original requests, including eligible accounts with no visit. Each worker polls for readiness. Cancel its coroutine to stop. Handle database and callback errors in the host and retry. The lower-level work method returns null if no shard is currently claimable. Only finish returning a result confirms a complete evaluation.
6. Read the selected profile through PostgresProfiles using the same namespace. Apply ProfileState.active for expiration. DEMAND suppresses new preparation. Reuse the shard policy and profile thresholds for the next cycle. The host remains responsible for scheduling and rate limits.

See the [consumer](../examples/consumer/src/distributed/kotlin/Distributed.kt) for the JDBC entry point and a local routing check.

## Consistency and resource limits

The writer barrier uses shared row locks during append and an exclusive update at closure. A worker locks a single unprocessed shard with SKIP LOCKED. Its counts commit atomically with the completion marker. On cancellation or connection loss before commit, another worker can replay the entire unfinished shard. Finished shards survive database and worker restarts. A worker holds one connection for a shard. Size the connection pool accordingly and avoid callbacks waiting on the same exhausted pool.

The reader uses keyset pagination over seconds, nanoseconds, event type and UUID. Changes precede simultaneous reads. Equal-time reads follow UUID order. The immutable stream is scanned once for validation and once per policy. Memory scales with keys, forecasts, cache capacity and page size in an active shard. Memory does not grow with the full event count. Each shard simulates an independent cold cache with 1,024 backing entries and 128 hot entries per policy. Sharding can change eviction behavior and leave allocated capacity unused.

The layout uses floorMod of JVM String.hashCode. Total and hourly quotas are split by quotient and remainder. The sum equals the source budget. All requests for a key must go to the same shard. Counts are summed before applying the [opening and repeat quality gates](automatic.md). The final profile upsert accepts one winner. Only that winner emits metrics. Competing finish calls return the same state with committed set to false. Counts must fit signed 32-bit integers. Overflow during aggregation fails the cycle.

Raw events persist after completion. Apply database access controls and a retention schedule. Archive or remove completed cycles only after all workers have stopped and audit needs have been met. The framework never deletes these records automatically.

## Verification

The storage integration suite exercises two writers across separate JVMs, duplicate and conflicting delivery, a failed worker, a PostgreSQL restart, concurrent shard claims and competing finalizers. The opt-in scale test uses an isolated temporary PostgreSQL instance and the pinned integration fixtures.

```sh
bash integration/run.sh setup
./gradlew :cacheoncue-storage:verifyStorage
./gradlew :cacheoncue-storage:scaleDistributed
```

The scale fixture writes 400 batches of 5,000 synthetic reads across 1,000 keys. Two worker coroutines process four shards with a shared 256 MiB JVM heap. PostgreSQL uses separate resources. The workload intentionally has no changes and a narrow access window. It verifies volume, restart semantics in the companion suite and accounting under repetition. It does not establish production latency or capacity for millions of distinct users.
