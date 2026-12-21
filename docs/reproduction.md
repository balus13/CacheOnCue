# Reproduce a CacheOnCue result

Use a clean checkout and synthetic inputs. Record the exact revision with `git rev-parse HEAD` and check `git status --short` before starting. Run commands from the repository root. Choose the smallest test that answers your question.

## 1. Do the published tables add up?

Run `python3 scripts/check_study.py` with Python 3.12. This offline check uses only the standard library. It checks 450 observations across 30 seeds, three regimes and five policies. It recomputes call totals, scores, means and counts above the 2% threshold. It cannot detect a consistent error in the underlying simulator.

For a manual cross-check, select EMPIRICAL in the [summary](../research/summary.csv). The wrong-version rate rises from 0.21% under stable demand to 3.82% under drift. The number of seeds above 2% rises from 0 to 30. Both cases use the same preparation plans. The historical filter provides no guarantee when conditions change.

The [timing pilot](../simulation/results/timing_summary.csv) measures a different outcome. For regular demand, compare R1Q with `DUAL_WINDOW_SHIFTED`. The second window buys 485 additional fast correct displays, adds 28 wrong versions and requires 5,600 extra attempts across 6,580 visits. In the churn scenario, compare R2Q with `DUAL_WINDOW_SHIFTED`. The extra window adds 349 wrong versions without gaining a single fast correct display. Keep both comparisons in your report.

## 2. Can I regenerate the adaptive study?

Use Python 3.12 in a fresh virtual environment. The install step needs network access.

```bash
python3.12 -m venv .tools/review
source .tools/review/bin/activate
python3 -m pip install numpy==2.3.5
bash scripts/replay_research.sh
deactivate
```

Expect 50 exhaustive checks, 450 result rows, 1,050 schedules and three matching CSV files. The script checks the [frozen inputs](../research/freeze.sha256) and works in a temporary directory. Keep Python assertions enabled. Review the [assumptions](../research/SPEC.md) before interpreting the results. A successful replay tests reproducibility. An independent implementation of the scoring and selection rules would provide a stronger check.

## 3. Can I run the Kotlin implementation?

Use an unprivileged Linux x86-64 environment with Java 17 or 21, Python 3.12, Node.js, Bash, curl, GNU coreutils, diff, unzip, tar and xz. Allow downloads from Maven Central. The adapter tests start temporary Redis and PostgreSQL processes on loopback. Use a disposable machine.

```bash
set -e
bash build.sh setup
bash integration/run.sh setup
bash verify-candidate.sh
bash examples/run.sh
python3 scripts/check_release.py
node scripts/check_site.cjs
```

Expect seven matching JARs, five matching simulation tables, a forecast for March 6, 2027 and 15 site scenarios. Inspect the [failure tests](../integration/README.md) for what happens during eviction, payment and database outages. Repeat in a separate checkout with the other Java version and a different time zone. Preserve mismatches before changing any reference data.

## Report what you observed

Record failures and partial runs alongside successful runs. Keep this record locally until you choose to share it. Remove credentials, identifiers, internal URLs and customer data. Follow the [security guidance](../SECURITY.md) for sensitive findings.

| Field | What to record |
|---|---|
| Context | Date, reviewer role, relationship to the project and any assistance |
| Revision | Commit SHA, local changes, OS, architecture, time zone and runtime versions |
| Scope | Checks attempted, skipped steps, commands and any modified inputs |
| Evidence | Expected and actual values, first mismatch, sanitized log excerpt |
| Interpretation | Which result you could reproduce and where the model may fail |
| Follow-up | One additional test or competing explanation worth investigating |

Synthetic trials cannot establish production latency, adoption or historical deployment. Separate any real deployment observations from this exercise.
