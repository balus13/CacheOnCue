# RC92 publication review

December 25, 2026 · Private evaluation · **Distribution on hold**

This review starts at `281c5cb`. The GitHub landing page still uses
`main` at `87a6741`. Branch content becomes the landing page only after
an approved update. Repository visibility is a separate decision.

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

The repository identifies Apache-2.0 and has 14 topics. Leave the website
field empty until a public destination is approved. Suggested short About text:

> Predictive caching for recurring visits. In a 12M-account simulation, 98.32% of first monthly opens had a saved snapshot in under one second. 29.62% had confirmed current data.

The [simulation](snapshot-study.md) counts one billing per account.
[Whole screens](../study/invoice/screens.md) use a separate denominator.
Neither measurement is a production guarantee or prediction accuracy.

## Before opening the repository

- Resolve the historical email exposure and recheck closed pull requests
  2 through 21, including commit links, before changing visibility.
- Review the completed MacBook day report. The earlier Compose, Kubernetes
  and smoke results cover 87a6741 with local chart adjustments. Repeat
  container verification on the exact frozen candidate.
- Run hosted Verify on the intended commit and confirm the separate notebook
  kernel test. Review the optional training dependency finding and the seven
  strict binary comparison findings in the [previous review](rc92-116-130.md).
- Reconcile [verification status](verification.md#rc92-readiness), obtain
  explicit release approval and verify the final commit and artifacts.
  This checklist authorizes no merge, tag, registry upload or visibility change.
