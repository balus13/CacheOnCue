# Private verification record

These results describe individual development snapshots. No hosted run or production
readiness is claimed. Use clean clones for each verification step.

| Snapshot | Procedure | Observation |
|---|---|---|
| 2.20.1 | scripts/local_verify.py, JDK 17 | Cluster timeout on a busy host. Repeated from storage verification through source packaging with unchanged limits. Passed. |
| 2.20.1 | JDK 21 | Tests, engine integration, package checks, formatting and diagnostics passed. Notebook TCP kernel was unavailable. All five code cells passed in-process. Docker Compose was unavailable. |
| 2.21.0 | bash study/parity.sh | All six consumers returned expected generations for 2,048 operations and 1,250 loads each. |
| 2.22.0 | SHARED_TEST=yes bash study/sdk-audit.sh | Six clients passed 20 waves of 128 readers with exactly one failed initial load and 20 successes. |
| 2.23.0 | bash study/hot-dotnet.sh | The single-key hit path dropped from 72 to 0 allocated bytes per hit on the measuring thread. |
| 2.24.0 and 2.25.0 | Native suites | Python cache tests, Go vet and race tests, TypeScript tests and NestJS example passed. Speedup is unmeasured. |
| 2.26.0 | [Wide measurements](../study/wide.csv) | Six clients passed on retry. The initial Kotlin failure remains unexplained. |
| 2.27.0 and 2.28.0 | [Offline forecasts](../validation/README.md) | Eight windows. Prior outputs were unchanged after excluding the additional logistic row. |
| 2.29.0 | python3 scripts/private_audit.py | Local inventory passed. Separate negative controls rejected write permissions, retained checkout credentials, disabled Gradle URL validation and a new NuGet dependency. |

## Open checks

- Repeat both hosted jobs when Actions capacity is available. Preserve branch protections.
- Verify the complete packaged candidate in a clean environment with Docker and a working Jupyter kernel.
- Inspect the full recovery log with the same cycle count used at launch. An initial pass through healthy, outage and recovered phases is insufficient.
- Resolve unexpected Kotlin counts before using wide results for capacity planning.
- Review dependency advisories and full history separately. Offline file signatures and dependency pins provide limited coverage.

## RC2 checks

The NestJS demo now pins 11.2.15. Its npm audit count fell from four high and
two moderate findings to zero. The SDK lockfile also returned zero. The HTTP
example passed. Compose configuration validation passed without starting Docker.
The local history check covered 968 objects in the reconstructed development
history before RC2. The complete upstream history remains unverified.
The Kotlin driver records the first mismatch by key, operation, expected count,
observed count, previous-read gap and operation duration. Timing includes this
instrumentation and is not directly comparable with the earlier trial.
