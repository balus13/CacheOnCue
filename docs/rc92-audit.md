# RC92 review and release decision

**Historical decision at RC92.** See the [stable release](../RELEASE.md). The [verification record](verification.md#rc92-readiness)
tracks work that was open at the time. This review uses e7aa41e as its input. The results below
cover the paths reviewed, with Boot 4 selected and Go on /v2.

## Read and forecast boundaries

- The display adapter checks authorization before storage access and again
  before returning a value. Retention defaults to 90 days. It can emit a saved
  copy first and then check the origin. A previous bill requires clear labeling.
  Always request authoritative data before an operation. The latency meter
  records delivery to the flow before UI rendering.
- A collector that cancels after the first frame can interrupt verification.
  Collect until a terminal state if the application requires confirmation.
  The host owns reconciliation of missed push events. Test with polling enabled
  unless an independent source revision check meets the same requirement.
- Billing jobs consume capacity when claimed. The database locks the cycle
  record to serialize quota decisions. A worker crash can consume capacity
  without completing a refresh. Filter obsolete visits before dispatch and
  monitor completed refreshes separately from claims.
- The Java model loader now checks the input width and finite feature values
  for every supported format. Ordinary ten-feature models must fall back
  when called through the fifteen-feature calendar path. Tests include
  three sets of 512 ordinary scores, 512 calendar scores, invalid inputs
  and the strategy bridge. AI remains optional. Shadow observations alone
  cannot authorize a payment or change a cache freshness policy.
- The [snapshot study](snapshot-study.md) used simulated accounts. Its 98.32%
  result includes historical copies. It cannot establish prediction accuracy
  or the proportion of screens rendered in under a second.

## Dependency review

The Maven and npm checks compare exact versions with the explicit version
lists in the [OSV exports](https://osv.dev/). The Python check also evaluated
PyPI ecosystem version intervals. Withdrawn records were ignored.

| Inventory | Unique entries | Matches |
|---|---:|---:|
| JVM runtime, compile and test configurations with Boot 4 | 128 | 0 |
| Boot 4 demo | 75 | 0 |
| Optional ONNX Runtime coordinate | 1 | 0 |
| npm lockfiles | 98 | 0 |
| Isolated notebook environment | 56 | 0 |
| Direct optional training pins | 8 | 1 |

[LightGBM 4.7.0](../SECURITY.md#optional-training-review) was removed from the trainer after this review.
See the updated training inventory in SECURITY.md. The ordinary JVM build does not install the Python training stack.
The scan does not cover all transitive training packages, version ranges
missing from the explicit JVM or npm lists, container images, operating
systems or runtimes. Go and the C# library declare no external runtime
packages. None of these results establishes absence of vulnerabilities.

| OSV archive | SHA-256 |
|---|---|
| Maven | `0080c510e80a17d663dc990a553f9de436f150209f856df776015c986c93bbb0` |
| npm | `d6acb66a2d30577ccfef1ea141a8631afadb3ae983a78c437a07803b53db1154` |
| PyPI | `ab485f11a7df3e76d88b9d25b7316dfa349c98714e9b66961d4269f0c1c864a1` |

## Local deployment follow-up

The previous Compose report ended in a refused HTTP connection. It did
not capture the application log. The demo image now grants its non-root
process read access to the packaged JARs even when a private build uses
a restrictive umask. The smoke script collects service state and a redacted
application log on failure before cleanup. Verify this on Docker Desktop
before starting the cluster checks. A successful Boot build alone cannot
confirm that the container starts.
