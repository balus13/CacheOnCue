# RC92 publication review

December 26, 2026 · Private evaluation · **Distribution on hold**

The [verification matrix](verification.md#rc92-readiness) records the checks on
`dd440c0`, the candidate promoted to the default branch on December 26.
The list below is a historical record of the earlier formatting review.

## Review checklist

| Step | Local work and evidence |
| --- | --- |
| 131 | Inventory the tracked sources and compare the main and candidate formatting baselines. All 30 Java files on main and all 31 on the candidate differed from the selected Java style. |
| 132 | Add EditorConfig defaults for whitespace, encoding, indentation and line endings. |
| 133 | Expand Spotless to cover 187 Kotlin files, including 108 outside the previous runtime scope. Of those, 34 needed formatting. |
| 134 | Apply the AOSP Java style. Give BridgeCheck explicit imports and readable control flow. Run the bridge with assertions enabled. |
| 135 | Format Python and the notebook. Keep the separate kernel check open. |
| 136 | Normalize TypeScript, JavaScript and HTML. Check the site against the saved results. |
| 137 | Verify six Go files with gofmt and preserve the /v2 module path. |
| 138 | Apply C# whitespace formatting and exercise the ASP.NET sample. |
| 139 | Format shell scripts and replace fragile source substitutions used by study scripts. |
| 140 | Format the C++ replay and Protobuf definition with the Google style. |
| 141 | Review affected SDK fingerprints and run the [v2 checks](../scripts/check_v2.py). |
| 142 | Run original and boundary traces with 2,048 operations per SDK. Loads matched at 1,250 and 1,024 respectively. |
| 143 | Check the JVM suite on Java 17 and 21. Each recorded 296 passing tests during this review. |
| 144 | Run Spotless and Detekt and document the [formatter workflow](formatting.md). |
| 145 | Add pinned cross-language checks to Verify and make Go formatting differences fail the job. Hosted execution remains open. |
| 146 | Review GitHub description, topics, license and landing page. Keep external settings unchanged. |
| 147 | Distinguish saved snapshots, confirmed current data and seven-source screens in the [README](../README.md). |
| 148 | Update the [quickstart](quickstart.md), documentation navigation, contributor guidance and release notes. |
| 149 | Review history exposure separately from branch and tag scans. Twenty closed pull requests still exposed older commit identities during review. |
| 150 | Check relative documentation links and local source packaging. Keep the release on hold pending the checks below. |

## GitHub presentation

Lead with saved snapshot availability. Keep freshness and the denominator
in the [simulation results](snapshot-study.md). The [seven-source screen
study](../study/invoice/screens.md) has a different denominator.

## Before opening the repository

- Review all commits and cached links for closed pull requests 2 through 21.
  All 20 heads were retrievable on December 26. The local audit flagged
  38 commit occurrences across these requests. They may overlap.
  Branch and tag checks do not cover these records.
- Verify the chosen revision on a clean host, including Compose, Kubernetes,
  both hosted jobs and the Python notebook in a separate kernel.
- Keep the [optional trainer](../SECURITY.md#rc92-training-recheck) on hold.
  Review [generated JVM differences](migration-v3.md#binary-migration-trial-december-25)
  for each host that upgrades without recompiling.
- Review package contents, dependency notices, checksums and the final SHA.
  Get explicit approval before opening the repository or distributing artifacts.
