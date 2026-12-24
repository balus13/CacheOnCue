# RC75 transfer risk protocol

Use the RC74 logs for development. At order 212 every one of the 603
shortened departure windows had zero prior events in the removed days.
Nevertheless 37 first departures would have been missed. Among extensions
585 of 603 relied on one event. The diagnostic table groups the same
events by several fields. Do not add counts across fields.

Reserve Houston 2011 and New York 2023 departures for evaluation after
RC78. Use local service dates of actual departures with a known aircraft,
the first observed per aircraft and month, April to June calibration,
July to December evaluation, seeds 212 to 231. These periods are distinct
but aircraft may recur. Pin the CRAN mirrors of hflights and nycflights23.

- hflights.rda 3bf861b9d7cd48e507f78d500dab732c4e176f979bc20d5ec8f0588f270d37a7
- flights.rda cc74170e67f453c58e10c3929eb0dae3e589f8699ff624ccc2b0161e32be8886

RC76 retains RC68 eligibility but charges one hypothetical loss per
removed day. For n historical months use (observed losses + width)/(n+2)
for the cost and observed gains/(n+2) for the benefit. These are ranking
scores, not estimated probabilities. Match cheapest donors with highest
benefits while strictly positive. Preserve whole ties and the daily cap.

RC77 compares one and two days per batch, choosing the larger total
margin, preferring a smaller width on ties and baseline at zero.
RC78 additionally requires six consecutive recent returns on both sides
and at least two historical events in the extension. If over half the
batch shares one center and extensions in that group rely predominantly
on single events, abstain from redistributing that batch. Use two-day
extensions on eligible recipients to assess support before choosing width.
The concentration check requires a strict majority of eligible recipients
at that center with exactly one supporting observation. No support also
means abstention.

Compare to unchanged clipped radius three and to RC68 with the same
shortlist. Require positive net hits on both fresh panels at every order,
no regression on 2013 departures and previous panels in aggregate,
equal loads and key-days and no higher daily peak. An abstention is not
a win. No automatic promotion or change to SDK defaults.
