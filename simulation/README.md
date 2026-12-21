# Synthetic replay

Run `bash verify-candidate.sh` after both setup steps in the root README. It runs compare.py and timing.py on copies and compares five CSV outputs with the reference files. Direct invocation of these scripts writes into their adjacent results directory.

The pilot covers seven source profiles and five seeds per scenario. It uses virtual time. The pilot and the separate adaptive research study use different assumptions.

## Policy identifiers

| Policy | Preparation | Shift within available source capacity |
| --- | --- | --- |
| ON_DEMAND | Load only on a visit | No |
| ALL_ACCOUNTS | Prepare every account daily | No |
| ONE_DAY | One day before the predicted visit | No |
| DUAL_WINDOW | Three days and one day before the predicted visit | No |
| DUAL_WINDOW_SHIFTED | Three days and one day before the predicted visit | Yes |
| R1Q | One day before the predicted visit | Yes |
| R2Q | Two days before the predicted visit | Yes |
| R3Q | Three days before the predicted visit | Yes |

The shifted policies delay work within the same 60-second release window when the source is busy. Jobs that cannot fit are skipped. The [timing summary](results/timing_summary.csv) compares the four shifted policies.
