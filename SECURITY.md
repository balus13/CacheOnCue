# Security policy

CacheOnCue v3.0.0-RC8 is an evaluation build for synthetic and offline evaluation workloads. The demonstration stores and network adapters are unsuitable for sensitive data. Run integration tests as an unprivileged user on a disposable machine. Keep test ports on loopback.

## Report a suspected vulnerability

Use [GitHub Private Vulnerability Reporting](https://github.com/balus13/CacheOnCue/security/advisories). Choose **Report a vulnerability** and confirm that the submission is private. If the button is unavailable, keep the details private until the maintainer provides a secure channel. Never put the report in an issue, pull request, discussion or public log.

Include the affected version or full commit SHA, runtime, component, expected behavior and observed impact. Describe the smallest reproduction using synthetic data. Remove credentials, account identifiers, endpoints and customer information. For a possible disclosure across accounts, use fictitious accounts and explain the expected access boundary.

The maintainer reviews reports privately and coordinates any fix and disclosure with the reporter. There is no guaranteed response time or support window. For ordinary functional defects, follow [the contribution guide](CONTRIBUTING.md).

The optional Prediction Engine uses plaintext IPv4 loopback listeners with a shared bearer token. Keep it on an isolated host with synthetic data. Do not forward the ports. Treat planning and admission as privileged operations. See the [engine limits](docs/engine.md) before running a worker.

The FastAPI, NestJS and ASP.NET Core inventory examples have no user authentication. Bind them only to loopback and use synthetic inputs. Each Python, Go, TypeScript or C# worker requires a trusted local engine and checks authorization again before loading the approved key. Keep the token outside notebook cells, logs and repository files.

## Private distribution checks

Run `python3 scripts/private_audit.py` from a full checkout. Inspect build/audit.json for npm lock entries, literal Gradle coordinates and Python extras. Checks cover tracked files, selected credential signatures, action references, the wrapper, npm registry and integrity fields, Python and Go runtime dependency policy. They do not resolve all transitive JVM dependencies, query vulnerability feeds or certify the absence of secrets. Run a separate advisory and full-history scan before any public distribution.

Use `python3 scripts/private_audit.py --public-check` to block distribution on incomplete history or author and committer addresses outside GitHub noreply. No addresses appear in the log. Review identities with contributors before any export. Never rewrite shared history automatically.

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
