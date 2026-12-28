# Security policy

CacheOnCue v3.0.0-RC92 is an evaluation build for synthetic and offline evaluation workloads. The demonstration stores and network adapters are unsuitable for sensitive data. Run integration tests as an unprivileged user on a disposable machine. Keep test ports on loopback.

## RC92 verification scope

The sole Spring module is cacheoncue-spring-boot4-starter. The default
Gradle graph contains 14 JVM modules. Earlier Boot 3 findings below apply
to older artifacts and their consumers. Do not add those artifacts back.
The trainer is separate from both the core and the SDK preview.
See the [public history check](#public-history-check) before distribution.

## Optional training review

The current [numeric trainer](optional-ai/README.md#training-and-retraining)
uses a digest-checked CatBoost 1.2.10 CLI and a dedicated Python environment.
It no longer installs the Python CatBoost, Matplotlib or Pillow packages.
Use only trusted inputs. Temporary numeric samples are written to a private
working directory. Choose a private filesystem with enough free space.
Review the CLI and ONNX Runtime independently of the Python package scan.
The following historical findings document previously used dependencies.

[GHSA-fhjh-xqqj-cjf5](https://osv.dev/vulnerability/GHSA-fhjh-xqqj-cjf5)
covers LightGBM 4.7.0 previously pinned by the optional Python trainer. It concerns
untrusted text models used for SHAP prediction. The trainer now excludes LightGBM and its converter. It fits
models locally and the Java runtime uses a separate scoring implementation.
Keep untrusted models out of training and defer distribution of the affected
training environment until a reviewed fix is available. See the
[dependency review](docs/rc92-audit.md) for scope and limitations.

## RC37 Spring review

Eight artifact matches represent seven distinct advisories on Boot 3.
The 61-coordinate example and 170-coordinate JVM inventory matched the same
seven advisories. The Boot 4 example had no explicit matches on 75 coordinates.
The Maven OSV snapshot SHA-256 was
`0080c510e80a17d663dc990a553f9de436f150209f856df776015c986c93bbb0`.
The offline scan checks explicit versions only. Historical counts below
describe earlier snapshots.

| Affected modules | Spring advisories |
| --- | --- |
| Boot autoconfigure and actuator autoconfigure 3.5.16 | CVE-2026-59414 |
| Beans 6.2.19 | CVE-2026-59282 |
| Web 6.2.19 | CVE-2026-47889, CVE-2026-59281 |
| Web MVC 6.2.19 | CVE-2026-47890, CVE-2026-47884, CVE-2026-59313 |

[CVE-2026-59313](https://spring.io/security/cve-2026-59313/) concerns plain-text
SSE with untrusted data in functional MVC handlers. The example uses annotated
controllers. The check flags RouterFunction, ServerResponse and event-stream
references in compiled CacheOnCue classes. Review host routes, streaming data
and configuration independently. Absence of markers does not remove the risk
from the dependency graph.

Before running private_audit.py --public-check, regenerate build/resolved.json
with inventoryResolved from the current checkout. The audit checks the Boot 4
declarations against the resolved graph and requires a full history review.

## Report a suspected vulnerability

Use [GitHub Private Vulnerability Reporting](https://github.com/balus13/CacheOnCue/security/advisories). Choose **Report a vulnerability** and confirm that the submission is private. If the button is unavailable, keep the details private until the maintainer provides a secure channel. Never put the report in an issue, pull request, discussion or public log.

Include the affected version or full commit SHA, runtime, component, expected behavior and observed impact. Describe the smallest reproduction using synthetic data. Remove credentials, account identifiers, endpoints and customer information. For a possible disclosure across accounts, use fictitious accounts and explain the expected access boundary.

The maintainer reviews reports privately and coordinates any fix and disclosure with the reporter. There is no guaranteed response time or support window. For ordinary functional defects, follow [the contribution guide](CONTRIBUTING.md).

The optional Prediction Engine uses plaintext IPv4 loopback listeners with a shared bearer token. Keep it on an isolated host with synthetic data. Do not forward the ports. Treat planning and admission as privileged operations. See the [engine limits](docs/engine.md) before running a worker.

The FastAPI, NestJS and ASP.NET Core inventory examples have no user authentication. Bind them only to loopback and use synthetic inputs. Each Python, Go, TypeScript or C# worker requires a trusted local engine and checks authorization again before loading the approved key. Keep the token outside notebook cells, logs and repository files.

## Private distribution checks

Run `python3 scripts/private_audit.py` from a full checkout. Inspect build/audit.json for npm lock entries, literal Gradle coordinates and Python extras. Checks cover tracked files, selected credential signatures, action references, the wrapper, npm registry and integrity fields, Python and Go runtime dependency policy. They do not resolve all transitive JVM dependencies, query vulnerability feeds or certify the absence of secrets. Run a separate advisory and full-history scan before any public distribution.

### Public history check

Use a full clone of the public repository with a fresh dependency inventory.

```bash
./gradlew --no-daemon -I scripts/resolved.gradle inventoryResolved
python3 scripts/private_audit.py --public-check --github-merges
```

All authors must use GitHub user noreply addresses. The same rule applies
to committers except for two-parent merges with the GitHub service address.
The offline policy pins 21 reviewed merges by object ID. For additional
merges, the opt-in flag sends commit IDs to the public GitHub API. Use it
only on public history. It requires a valid signature reported by GitHub,
the GitHub web-flow account, matching parents and a merged PR into this
repository's main with the same merge and head IDs. API errors stop the
check. Without the flag, unlisted service merges fail strict review.

The default inventory command reports counts without enforcing the strict
gate. Check other refs, historical PRs and cached links separately. Never
rewrite shared history automatically.

Run `python3 scripts/history_audit.py` from a complete, non-shallow mirror
containing all intended refs. The scanner examines reachable Git blobs and commit
messages for selected credential formats, reports object IDs only and fails on a
match. A reconstructed development checkout covers only its local history.
Run `npm audit` independently in typescript and examples/nestjs. The example
has separate dependencies. A clean report is specific to the advisory data at
execution time. Never submit project source, private credentials or repository
history to a public scanner.

To check declared Maven coordinates locally, obtain the public
[OSV Maven snapshot](https://osv-vulnerabilities.storage.googleapis.com/Maven/all.zip).
Run `python3 scripts/private_audit.py` and
`python3 scripts/offline_advisories.py /path/to/all.zip`.
No dependency list leaves the machine. This limited check uses explicit version
lists only. It misses range-only records, unlisted versions, indirect dependencies
and dependencies declared dynamically. Review the actual resolved graphs before
production roll-out. Keep downloaded advisory databases outside the source tree.

### Resolved dependencies

Run these steps from the repository root with a populated Gradle cache.
The init script enumerates resolved compile, runtime and test runtime artifacts
of the fourteen JVM modules, including transitive dependencies. Run with
`-p examples/spring` separately after the local Maven build to check that consumer.
Use examples/spring/build/resolved.json as its inventory.

```sh
bash gradlew --offline -I "$PWD/scripts/resolved.gradle" inventoryResolved
python3 scripts/offline_advisories.py /path/to/all.zip --inventory build/resolved.json
```

For RC10 the database SHA-256 was
`47d23b46595c6de03f239bebd1f4b0a89be18525db0f2e72185c039fb80e36af`.
The initial 106 coordinates had 35 advisory and artifact pairs. After upgrading
Jackson, Log4j, Tomcat, Netty and Guava, 112 coordinates had six pairs.
These are version matches. Reachability depends on application configuration.
Build plugins, shaded dependencies, range-only entries and application-specific
version overrides require separate review.

| Component | Advisory identifiers still matched |
| --- | --- |
| Spring Boot 3.5.16 autoconfigure and actuator autoconfigure | GHSA-qrf8-rpgm-gx6r |
| Spring Web 6.2.19 | GHSA-53cv-4frm-9p27, GHSA-549f-4rpc-3rw9 |
| Spring Web MVC 6.2.19 | GHSA-j9f9-w8pj-32f8, GHSA-pc63-qcmh-9cmg |

Keep the public release blocked pending remediation or review. The scanner
continues to fail on matching entries. No advisory is suppressed.

### RC11 consumer comparison

Check each consumer separately. The combined development graph includes the
legacy starter. Resolve a single runtime with the local repository populated.

```sh
bash gradlew --offline -p examples/spring -PbootLine=4 clean installDist -I "$PWD/scripts/resolved.gradle" inventoryResolved
python3 scripts/check_spring.py 4
python3 scripts/offline_advisories.py /path/to/all.zip --inventory examples/spring/build/resolved.json
```

Use 3 in both commands to check the older line. The Boot 4.0.10 fixture
resolved 75 external coordinates with zero explicit matches against the
same snapshot used for RC10. Tomcat 11.0.27 matched GHSA-hjgg-fgrg-v37h
before pinning 11.0.30. The Boot 3 findings remain open for users of that
artifact. The dependency graph of a host application can differ from the
fixture. Verify it separately before use.

### RC14 dependency review

The default demo now installs the Boot 4 starter. The Boot 3 starter remains
available explicitly. Both isolated demo builds passed the management and
recovery checks. With the same pinned database, the full Gradle inventory
(173 coordinates) and Boot 3 demo (61) each matched the same six artifact
pairs above. The Boot 4 demo (75) had zero explicit matches. This does not
resolve the five distinct advisories on Boot 3. Do not mix Spring 7
components into a Boot 3 host to clear these findings.

Save each demo inventory before cleaning the next build. Use one invocation
to compare inventories against identical database bytes. A finding in any
inventory fails the entire command. No dependency list leaves the host.

```bash
python3 scripts/offline_advisories.py /path/to/all.zip \
  --sha256 47d23b46595c6de03f239bebd1f4b0a89be18525db0f2e72185c039fb80e36af \
  --inventory build/resolved.json --inventory build/boot3.json --inventory build/boot4.json
```

The digest pins this historical comparison only. Review and update the
database independently before any future distribution.

### RC21 Spring compatibility review

Use Boot 4 for new integrations. The compatibility starter retains Boot
3.5.16 with Framework 6.2.19. The following assessment covers the shared
CacheOnCue controller, its auto-configuration, both line adapters and the
inventory demo. No affected usage was identified in that scope. Customer
controllers, security rules, proxies, views and runtime overrides require
their own review.

| Spring advisory | Evidence in the starter and demo | Host review |
| --- | --- | --- |
| [CVE-2026-59414](https://spring.io/security/cve-2026-59414/) | Management is opt-in. CacheManagement checks a bearer credential in each operation. No EndpointRequest or PathRequest use was found. | Review host path matchers, including separately configured actuator access. |
| [CVE-2026-47889](https://spring.io/security/cve-2026-47889/) | Servlet MVC on Tomcat. Neither WebFlux nor the Jetty server is installed in the demo. | Check reactive Jetty adapters and response cookies. |
| [CVE-2026-59281](https://spring.io/security/cve-2026-59281/) | Responses contain structured data, metrics text or an empty body. No binding error HTML rendering. | Review escaped binding errors rendered by views. |
| [CVE-2026-47890](https://spring.io/security/cve-2026-47890/) | No server-sent event stream or fragment rendering. | Review streamed view fragments. |
| [CVE-2026-47884](https://spring.io/security/cve-2026-47884/) | Explicit REST mappings with no XSLT view resolution or catch-all view route. | Check implicit view selection and XSLT configuration. |

For these specific advisories Spring lists Boot 3.5.18 and Framework
6.2.20 fixes under enterprise support. Existing customers with access
should use compatible vendor-maintained versions and repeat the review
on their resolved application. No enterprise artifacts are bundled.
The corresponding public fixes are Boot 4.0.10 and Framework 7.0.9.
These are fix levels for this list only.

The installed-demo check pins the reviewed coordinates and scans compiled
starter and demo classes for selected references. It cannot prove absence
of vulnerable behavior, especially with reflection or external configuration.
Neither the scan nor this review suppresses an advisory. Keep the combined
dependency check blocking public distribution until the remaining Boot 3
risk is resolved.

### RC30 resolved inventory review (2026-12-23)

The updated Maven snapshot includes two additional explicit matches on
the RC28 Boot 3 demo. [CVE-2026-47857](https://spring.io/security/cve-2026-47857/)
affects older Reactor Core lines. RC30 pins Reactor Core 3.8.9 on the
Boot 3 and Lettuce paths, matching the Boot 4 demo. Both demos and the
Lettuce recovery test passed. A host that enforces a different platform
or BOM must verify its own resolved graph. Retest custom reactive usage.

[CVE-2026-59282](https://spring.io/security/cve-2026-59282/) also matches
spring-beans 6.2.19. The demo check now looks for selected MVC binding
references. No explicit WebDataBinder, ModelAttribute or InitBinder usage
was found in the reviewed starter and demo. This is not a reachability
proof. Review host data binding and controller configuration separately.
The vendor lists 6.2.20 under enterprise support. Keep this finding and
the five above open.

| RC30 inventory | Distinct coordinates | Explicit version matches |
|---|---:|---:|
| JVM modules including tests | 170 | 7 |
| Boot 3 demo | 61 | 7 |
| Boot 4 demo | 75 | 0 |
| SDK and NestJS npm locks | 98 | 0 |

The seven pairs represent six distinct advisories. The full and Boot 3
lists overlap. Both scans use explicit versions, ignore withdrawn records
and do not evaluate ranges. Zero matches is not a security clearance.
For repeatability, download the [npm database](https://osv-vulnerabilities.storage.googleapis.com/npm/all.zip)
and Maven database separately. Run private_audit.py and resolve the graphs
as above, then use the corresponding snapshot digests:

```sh
python3 scripts/offline_advisories.py /path/to/Maven.zip --inventory build/resolved.json --sha256 45766041773f2e9dd80367bdf8495f6a153c2346474e3264a48b81a696b86879
python3 scripts/offline_advisories.py /path/to/npm.zip --npm --sha256 07eee1466d0ac72221fc0f95087431aca9dabcf807a8cd914261b57cbb7f6ce6
```

Use new digests only after reviewing a refreshed inventory. No waiver
or external publication is authorized.

### RC32 scope

The demo check scans every installed CacheOnCue JAR, including core and
storage, for the original six sets of review markers. This detects direct references
in compiled classes. It cannot rule out reflective calls, framework defaults,
external configuration or other host code. Keep the Boot 3 findings open
even when the marker check passes. Review the host's resolved graph separately.

The former Linux CPython 3.12 training inventory included
Pillow 13.0.0 via CatBoost and matplotlib. [GHSA-rr9w-vmjp-9cg9](https://osv.dev/vulnerability/GHSA-rr9w-vmjp-9cg9)
concerns ImageMath. These numeric training scripts do not process images.
Keep this environment separate and private pending a reviewed fix. Recheck
the full lock on each target platform. It is a snapshot, not a signed lock.

### RC92 training recheck

The 11-package Linux CPython 3.12 training lock excludes the original
CatBoost to Matplotlib to Pillow dependency chain. Recreate the environment
instead of upgrading one containing those packages. The CLI is a separate
binary and is not covered by the PyPI scan.

For a repeat check, download the [PyPI OSV archive](https://osv-vulnerabilities.storage.googleapis.com/PyPI/all.zip)
and review its digest. The command below uses the archived digest and exits
nonzero on matches. Refresh the digest deliberately when the database changes.
It checks explicit affected versions and PyPI ecosystem ranges. It does not
audit other platforms or dependencies outside this inventory.

```bash
python3 scripts/check_trainer.py /path/to/PyPI.zip --sha256 576d298fbafbad97c73224e97d94f87815206cd9189a9a73ecbcc5f2423e643a
```
