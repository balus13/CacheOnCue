# Synthetic replay

Run `bash verify-candidate.sh` after both setup steps in the root README. It runs compare.py and timing.py on copies and compares five CSV outputs with the reference files. Direct invocation of these scripts writes into their adjacent results directory.

The pilot covers seven source profiles and five seeds per scenario. It uses virtual time. Labels in the frozen data are Cyrillic. А reads on demand, Б prepares every account, В prepares one day ahead, Г uses two windows and Д also shifts work within source capacity. R1Q is the one-day comparison with shifting. The pilot and the separate adaptive research study use different assumptions.
