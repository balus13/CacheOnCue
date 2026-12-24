# RC81 to RC86 protocol

The existing RC78 constructor must continue to use guarded scoring.
Expose RC77 via an explicit adaptive option. Score alternatives in
shadow mode only. Never apply a recommendation to service traffic.

Use one source, time zone and calendar per group. Fewer than 20 selected
keys means insufficient support. Otherwise classify a group as irregular
if fewer than half have six consecutive recent returns, concentrated if
a strict majority share one center, and regular otherwise.

Require three consecutive prior monthly reports for this group and zone,
available by local month start and each with at least 20 keys. Score both
paired RC68 and adaptive RC77 on the same keys every month, even when
the baseline is recommended. For eligibility require a positive combined
gain, no loss in the last month and at least two positive months. Prefer
the larger combined gain and break ties toward adaptive. Suppress paired
for irregular groups. Reject duplicate eligible reports.

If the recent-return share changes by at least 25 percentage points or
total variation distance between center distributions reaches 0.25,
return to baseline. Compare the current batch with pooled counts over
three previous batches. Use calendar bins 1–7, 8–14, 15–21, 22–28 and
29–31. All thresholds are heuristics fixed before evaluation.

Reserve BTS 2019 departures from Atlanta and Denver and the SNAP
Stack Overflow sender subset with positive IDs congruent to 5 modulo
50. Use local service dates and July to December with April to June
calibration for airports. Use the RC60 UTC dates for senders. Airports
may share aircraft. Each six-month run begins with three baseline
months. Keep orders 212 to 231 separate. Compare selected net hits
against baseline and both static planners, with and without drift
protection. Require positive net gains at every order on each new panel
and no regression in aggregate on the earlier panels for wider use.
No change to defaults regardless of results.
