# Security policy

CacheOnCue v2.2.0 is an evaluation build for synthetic and offline evaluation workloads. The demonstration stores and network adapters are unsuitable for sensitive data. Run integration tests as an unprivileged user on a disposable machine. Keep test ports on loopback.

## Report a suspected vulnerability

Use [GitHub Private Vulnerability Reporting](https://github.com/balus13/CacheOnCue/security/advisories). Choose **Report a vulnerability** and confirm that the submission is private. If the button is unavailable, keep the details private until the maintainer provides a secure channel. Never put the report in an issue, pull request, discussion or public log.

Include the affected version or full commit SHA, runtime, component, expected behavior and observed impact. Describe the smallest reproduction using synthetic data. Remove credentials, account identifiers, endpoints and customer information. For a possible disclosure across accounts, use fictitious accounts and explain the expected access boundary.

The maintainer reviews reports privately and coordinates any fix and disclosure with the reporter. There is no guaranteed response time or support window. For ordinary functional defects, follow [the contribution guide](CONTRIBUTING.md).

The optional Prediction Engine uses plaintext IPv4 loopback listeners with a shared bearer token. Keep it on an isolated host with synthetic data. Do not forward the ports. Treat planning and admission as privileged operations. See the [engine limits](docs/engine.md) before running a worker.

The FastAPI, NestJS and ASP.NET Core inventory examples have no user authentication. Bind them only to loopback and use synthetic inputs. Each Python, Go, TypeScript or C# worker requires a trusted local engine and checks authorization again before loading the approved key. Keep the token outside notebook cells, logs and repository files.
