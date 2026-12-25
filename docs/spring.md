# Spring Boot integration

RC92 verifies Spring Boot 4 only. Use `CACHEONCUE_BOOT4_ONLY=1` for the local verification matrix. See [scope and exclusions](../SECURITY.md#rc92-verification-scope). The Boot 3 starter provides experimental compatibility for existing Boot 3 hosts. Choose one starter per application. Both use the same package, properties, loader
and HTTP contract. Installing both places duplicate classes on the classpath.
The demo defaults to Boot 4. Existing Boot 3 hosts can explicitly select the older demo with `-PbootLine=3`. Review the [open findings](../SECURITY.md) before using it.

| Application | Artifact in io.github.balus13.cacheoncue | Demo flag |
| --- | --- | --- |
| Spring Boot 4.0.10 (default) | cacheoncue-spring-boot4-starter | Optional `-PbootLine=4` |
| Spring Boot 3.5.16 (experimental) | cacheoncue-spring-boot-starter | Required `-PbootLine=3` |

Both starters declare the same capability in their Gradle Module Metadata.
Gradle rejects the mixed compile and runtime graphs unless a host overrides
conflict resolution. Maven POMs cannot express this capability. Check the
dependency tree on Maven or POM-only builds and exclude the other starter.
Do not resolve the conflict by forcing a Spring major version.

For a Boot 3 host retaining the compatibility line use
`implementation("io.github.balus13.cacheoncue:cacheoncue-spring-boot-starter:3.0.0-RC92")`.
For an application already using Boot 4, replace the old dependency with
`implementation("io.github.balus13.cacheoncue:cacheoncue-spring-boot4-starter:3.0.0-RC92")`.
Remove Boot 3 dependency management before resolving the new graph. Verify
the host uses the Boot 4 health contributor and JDBC auto-configuration packages.
Check both the running application and its dependency graph if the host overrides
Reactor, Kotlin or embedded Tomcat versions. Keep Reactor Core compatible with
Spring MVC 7 for suspending management methods. Revert the host and starter
together if a migration fails. No snapshot schema change is required.

Each starter targets Java 17 or 21. It brings in MVC, JDBC, Actuator, Kotlin reflection and the storage module. The starter binds a single cache of UTF-8 snapshots to a host-supplied SnapshotLoader and DataSource. The embedded web server is a dependency even if management is disabled. The library does not automatically enroll a service in distributed replay.

## Run the local example

From the repository root, build the artifacts into the local Maven directory and install the [demo](../examples/spring/src/main/kotlin/Inventory.kt). The Compose file builds an image from that distribution.

```bash
./gradlew publish
./gradlew -p examples/spring -PbootLine=4 clean installDist
python3 scripts/check_spring.py 4
cd examples/spring
export PG_PASSWORD="$(openssl rand -hex 24)"
export REDIS_PASSWORD="$(openssl rand -hex 24)"
export ADMIN_ENABLED=true
export ADMIN_TOKEN="$(openssl rand -hex 32)"
docker compose up -d --build
python3 check.py live
curl -fsS http://127.0.0.1:8080/demo/inventory
curl -fsS http://127.0.0.1:8080/actuator/health
docker compose down
```

The demo uses disposable local data. It publishes the application on loopback only. PostgreSQL and Redis have no host ports. Keep generated credentials out of source control. Leave ADMIN_ENABLED unset to disable the administrative routes. The test script requires administration enabled and operates on the synthetic key item-42. Run it against this fixture only.

## Embed in a service

Use the [example build](../examples/spring/build.gradle) for repository configuration. Add the starter and the PostgreSQL driver. Register a SnapshotLoader bean whose suspend function resolves a complete snapshot from an opaque key. Include tenant, authorization scope and schema in the key. Enforce authorization in the application before every read. Inject `TieredCache<String>` and call `cache.get(key)` from a coroutine. Spring closes the cache on shutdown.

```kotlin
@Bean
fun loader(): SnapshotLoader = SnapshotLoader { key -> inventory.snapshotFor(key) }
```

See [application.yml](../examples/spring/src/main/resources/application.yml) for all values. Set cacheoncue.enabled explicitly. Provide a stable namespace and a Redis password or a custom HotSnapshots bean. The default namespace is empty and fails validation when enabled. Use a new namespace for an incompatible payload format. An existing TieredCache bean suppresses the starter's auto-configuration. Schema installation is off by default. Run PostgresSnapshots.install with migration privileges or enable install-schema only for a suitable environment.

The default age limit is 96 hours. Background refresh starts after 15 minutes, with 16 concurrent source loads and 1,024 pending keys. Source timeout is 10 seconds. The Redis TTL is 24 hours and socket timeout is one second. The bundled RESP client uses plaintext on a trusted network. For external infrastructure, use an authenticated encrypted tunnel or supply a TLS-capable HotSnapshots implementation. Configure JDBC connection and query timeouts independently.

## Operate the cache

Set cacheoncue.management-enabled to true and supply a dedicated management-token of 32–512 printable non-space ASCII characters. Requests must include an Authorization header with the Bearer scheme. The administrative token grants access across the configured namespace. Use opaque keys with letters, digits, underscores and hyphens only, up to 128 characters. Deploy behind TLS and an access-controlled network boundary. The example has no rate limiting, token rotation service or per-tenant administrative roles.

| Route | Result |
|---|---|
| GET /cacheoncue/v1/stats | Aggregate counters and cumulative read time. No snapshot payloads. |
| POST /cacheoncue/v1/entries/{key}/refresh | Force a source load and return 204. |
| DELETE /cacheoncue/v1/entries/{key} | Invalidate the current revision and return 204. The source record is untouched. |
| GET /actuator/health | Check the snapshot table and probe a reserved Redis revision. |

The administrative controller returns 401 for missing or invalid credentials, 400 for invalid key syntax, 409 for a superseded revision and 503 for a failed operation. Disabled routes return 404 in the fixture. These synchronous servlet calls occupy a request thread until completion. Scope management traffic accordingly.

The demo exposes detailed health only for local testing. PostgreSQL failure reports DOWN. An unreachable hot tier reports DEGRADED in the component details while the durable path remains available. A readiness check does not exercise the application loader or validate write permissions.

## Verify fault recovery

With the repository's pinned fixtures installed, run `python3 integration/probe.py --spring` after installDist. The test starts the application twice, checks disabled and protected routes, stops Redis and checks that a PostgreSQL hit avoids a source load, then restarts both stores in turn. For the isolated Compose variant run `bash examples/spring/verify-compose.sh`. It creates a unique project on loopback port 18080 and removes its own test volumes on exit.

## Check the application classpath

On a POM-only build, run one of these checks against the packaged application
or its directory of runtime libraries, replacing the path as appropriate.

```bash
python3 scripts/check_spring_host.py 4 target/application.jar
python3 scripts/check_spring_host.py 3 target/dependency
```

The check expects conventional artifact filenames in BOOT-INF/lib or a
flat runtime directory. It rejects both starters together, missing or duplicate
required modules, and mismatched Boot and Framework majors. Shaded or renamed
libraries require a separate dependency review. The default check covers compatibility only.
Add `--require-fixes` to check the reviewed release lines and patch levels
for the [seven advisories](../SECURITY.md#rc37-spring-review). Missing,
mixed and prerelease versions of the checked modules fail the strict check.
The actuator autoconfigure module is optional and is checked when present.
JAR names alone cannot authenticate the contents.

After building both starters locally, run
`bash gradlew -p examples/spring verifyExclusiveStarters` to check that
adding the second starter produces a Gradle capability conflict on both
classpath variants. Run again with `-PbootLine=3` to test the reverse order.

## Patched Boot 3 check

Use a clean checkout with the local starter artifacts and an authorized
enterprise repository already configured for the demo build. Keep repository
credentials outside the project. The optional consumer profile requests the
vendor BOMs for Boot 3.5.18 and Framework 6.2.20. It does not modify the
starter POM or silently retry with the old versions if resolution fails.

```bash
set -e
bash gradlew -p examples/spring -PbootLine=3 -Pboot3Patched=true clean installDist verifyExclusiveStarters -I "$PWD/scripts/resolved.gradle" inventoryResolved
python3 scripts/check_spring.py 3 --require-fixes
python3 integration/probe.py --spring
python3 integration/probe.py --refresh
```

The fixture expects these exact releases for reproducibility. Review any
newer version before updating its pins. Rescan the resolved demo inventory
and the complete JVM build with a current Maven OSV snapshot. A patched host
does not change the default dependencies of the distributed starter.
