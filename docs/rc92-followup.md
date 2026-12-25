# Private RC92 follow-up, checks 91–105

Base 87a6741. Keep distribution on hold. No change to the version, Go
module path, archive age or default scheduling policy.

| Check | Evidence |
|---|---|
| 91 | Removed LightGBM and its ONNX converter from new training. Retained Java CUE2 compatibility. Refit two windows in shadow and compared 512 vectors per remaining ten-feature model with the Java reader. |
| 92 | Six training pins resolve to 26 packages on Linux CPython 3.12. pip check passed. [Pillow remains flagged](../SECURITY.md#optional-training-review) in the archived PyPI OSV database. No image processing in these training scripts. |
| 93 | Clean local JVM matrix at be214d3. JDK 17 in Tokyo time and 21 in UTC each ran 288 tests with zero skips, errors or failures. Each API comparison matched 270 declarations across 14 modules. |
| 94 | All six SDKs coalesced 20 waves of 128 readers after one initial failure. Six post-collection measurements per SDK stayed below the 8 MiB drift gate. Largest positive drift was 137,256 bytes. This short check cannot exclude long-term leaks. |
| 95 | Two additional tests on both JDKs covered recreation, offline confirmation, duplicate notifications and 1,152 concurrent reads across three cache instances. PostgreSQL 16.6 and separate JVMs preserved a revision-2 display across restart and repaired it to revision 7 without a push. Concurrent claim limits and stale-write rejection passed. |
| 96 | Three stable 12M populations, 94,800,255 opens. The reference seed matched the original 21 source-month rows. |
| 97 | Weekend, simulated closure and shifted billing date in a paired 1.2M simulation. |
| 98 | More irregular cohorts and skipped visits reduced snapshot coverage below 98%. |
| 99 | Compared four policies with identical source-month preparation counts. |
| 100 | [Paced claims in shadow](../study/invoice/README.md) improved confirmation while reducing the snapshot margin. Do not enable automatically. |
| 101 | Each SDK passed two 2,048-operation traces with exactly 1,250 and 1,024 source calls. This covers shared semantics, not every language-specific API. |
| 102 | Reviewed source baseline, JVM API and Go /v2 external consumer passed. Go vet and three race runs passed. |
| 103 | Tested local Maven consumers for Kotlin and Java, a Python wheel in a fresh environment, a Go consumer with a local replacement, an npm tarball with NestJS and a NuGet package with ASP.NET Core. No registry deployment. |
| 104 | [Trial sizing](rc92-sizing.md) covers 100k, 1M, 4M and 12M. |
| 105 | The [verification record](verification.md#rc92-readiness) tracks environment and privacy dependencies. |

The MacBook report confirms Compose at 87a6741. Helm timed out before
the pilot was ready. Service-link injection of a TCP URL into REDIS_PORT
reproduces a Spring binding failure. The chart now disables service links
and passes Helm lint and both template variants. Confirmation on a live
cluster remains necessary. The long RC22 result does not qualify RC92.
