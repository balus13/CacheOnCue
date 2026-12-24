# Prediction Engine v3.0.0-RC90

The optional cacheoncue-engine module runs the monthly predictor, cohort timing model and traffic guard behind two interfaces. The application still owns authorization, payloads, storage, invalidation, demand reads and the actual source call. It can run without the engine.

## Run a synthetic replay

Use a full JDK 17 or 21 and Python 3.9 or newer. From the repository root run

```sh
./gradlew :cacheoncue-engine:test :cacheoncue-engine:installDist
python3 integration/engine.py
```

The smoke check launches the installed program on ephemeral IPv4 loopback ports and stops it after one HTTP call. Its [request](../examples/engine/plan.json) replays May 2024. The expected profile is ECONOMY. The first job is HOT at 2024-05-15T00:00:00Z with an exclusive deadline five minutes later. That interval has expired. A real-time claim for this historical job cannot succeed. The [integration tests](../framework/engine/src/test/kotlin/EngineTest.kt) use a controlled clock to exercise live dispatch.

For a local session, generate a disposable token, start the service in the background and use the same shell for the request.

```sh
export CACHEONCUE_TOKEN="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
framework/engine/build/install/cacheoncue-engine/bin/cacheoncue-engine \
  demo west 2024-05 UTC 10 2 500 8088 9090 &
engine_pid=$!
# Wait for the readiness line.
curl --fail --silent --show-error \
  -H "Authorization: Bearer $CACHEONCUE_TOKEN" \
  -H 'Content-Type: application/json' \
  --data-binary @examples/engine/plan.json http://127.0.0.1:8088/v1/plan
kill "$engine_pid"
unset CACHEONCUE_TOKEN
```

Arguments are isolation domain, source, local cycle (YYYY-MM), IANA zone, cycle limit, UTC hour limit, additional traffic in basis points, HTTP port and gRPC port. Zero selects an ephemeral port. The example permits 5% more source calls than the closed demand trace. Of the two trials, 101 calls fit the ceiling of 105 and 111 do not.

## Shared transport contract

Use the [Protobuf schema](../framework/engine/src/main/proto/prediction.proto) for gRPC and the equivalent ProtoJSON for HTTP. Both transports accept a bearer token through authorization metadata. Use a randomly generated token of 32 to 256 URL-safe characters. Requests are limited to 1 MiB. Send an HTTP POST with application/json. JSON uses lower camel case and a decimal string for the 64-bit revision. Default values can be omitted in replies, including an empty jobs array.

| HTTP | gRPC method | Decision |
| --- | --- | --- |
| /v1/plan | cacheoncue.v1.Prediction/Plan | Replace the current proposal or return an exact replay |
| /v1/claim | cacheoncue.v1.Prediction/Claim | Charge an eligible job once immediately before dispatch |

A claim carries the exact scope returned by Plan and one key from its jobs. For example

```json
{
  "scope": {
    "version": "v1", "domain": "demo", "source": "west",
    "cycle": "2024-05", "revision": "1", "cutoff": "2024-05-01T00:00:00Z"
  },
  "key": "sku1"
}
```

The server binds one domain, source and month. Each revision represents the **complete** plan for that scope. Do not use successive revisions to append pages. Reuse an identical request to recover a lost plan reply. Increment the revision and keep the cutoff monotonic for replacements. A new revision immediately invalidates old proposals and retains spent capacity. Invalid requests leave the current revision in place.

- Use opaque ASCII identifiers containing letters, digits, underscore, period or hyphen, at most 96 characters. Do not send snapshot contents, names, raw account numbers or credentials in the body.
- Submit 1 to 1,024 distinct candidate keys, up to 48 finalized payment instants per key, and at most 4,096 finalized observations across cohorts. The application resolves payment revisions and retractions before sending them. Timestamps are UTC instants except the sample anchor, which is local civil time. Optional localHour defaults to noon.
- The predictor estimates a date from three previous payment months. Cohort history adjusts timing and estimates freshness. The engine proposes at most one HOT job per eligible key. The two civil windows in the [baseline fixtures](../conformance/README.md) describe a separate strategy.
- The trial must compare the same closed population for both policies. Missing evidence, offline mode, excessive traffic or poor quality can return DEMAND with no jobs. Missing or irregular payments can leave no forecasts.
- Plan does not reserve quota. Claim uses server time, an inclusive due instant and an exclusive deadline. Only ACCEPTED with the matching job authorizes execution. DUPLICATE, OUTSIDE_WINDOW, HOUR_LIMIT and CYCLE_LIMIT never authorize work. A failed source call or lost claim reply does not refund capacity.

| Failure | HTTP | gRPC |
| --- | --- | --- |
| Bad credential | 401 | UNAUTHENTICATED |
| Invalid input or scope | 400 | INVALID_ARGUMENT |
| Stale revision, conflict or unplanned key | 409 | FAILED_PRECONDITION |
| Oversized request | 413 | RESOURCE_EXHAUSTED |

## .NET worker

The [C# SDK](dotnet.md) uses HTTP ProtoJSON. The verifyDotNet task tests the packaged client against the same fixed-clock server.

## TypeScript worker

The [Node.js SDK](typescript.md) checks HTTP admission against a fixed-clock JVM in the verifyTypeScript task.

## Go worker

The [Go SDK](go.md) uses HTTP ProtoJSON and shares the fixed-clock admission scenario with Python.

## Python worker

The [Python SDK](python.md) uses the HTTP endpoints. The installed wheel is tested against a JVM server with a fixed clock.

## JVM worker

Use `io.github.balus13.cacheoncue:cacheoncue-engine:3.0.0-RC90` for the generated stubs and [RemotePlanner](../framework/engine/src/main/kotlin/RemotePlanner.kt). The caller owns the channel. Supply an authenticated blocking stub on a worker thread. Never call the planner on the demand read path.

```kotlin
val planner = RemotePlanner(authenticatedStub, 2_000)
val plan = planner.plan(request) ?: return
for (job in plan.jobsList) {
    schedule(job.due) {
        val approved = planner.claim(plan, job) ?: return@schedule
        cache.prepare(approved)
    }
}
```

Here schedule is an application-provided scheduler accepting a suspending task. Check local authorization and generation before fetching. A timeout, unavailable server, exhausted transport or obsolete revision yields null. A cancelled RPC also yields null when the peer resets a stream. A cancelled local gRPC context or an interrupted worker propagates the cancellation. Configuration and authentication errors propagate to the worker. Stop speculative work on any failure. Keep cache reads, manual refresh and invalidations independent.

## Operational limits

The private server listens only on 127.0.0.1 and uses plaintext. One trusted controller supplies trial and history data. Anyone with its token can replace the plan and claim work. Keep the process on an isolated development host using synthetic data. There is no remote deployment or multi-tenant authentication configuration.

The current revision and budget live in memory. A restart loses them. Stop dispatch, reconcile consumed keys and quotas externally, and resume only with safe remaining allocations or a new cycle. Never start multiple authorities against the same allowance. To roll back, stop the worker and continue local reads. The engine does not migrate cache data.
