"""Convert the pinned public transaction panel to local anonymous replay rows."""

from hashlib import sha256
from pathlib import Path
import sys
import pyreadr

archive, out = map(Path, sys.argv[1:])
if (
    sha256(archive.read_bytes()).hexdigest()
    != "1fa0700033f1e5d9bb6b09e2be063d8d68474d346e95c50f2833e09d083e0007"
):
    sys.exit("Unrecognized Complete Journey data")
df = pyreadr.read_r(str(archive))[None]
if len(df) != 1469307 or df.household_id.nunique() != 2469:
    sys.exit("Unexpected panel")
dates = df.transaction_timestamp
rows = df[(dates.dt.year == 2017) & (df.quantity > 0) & (df.sales_value > 0)]
times = rows.transaction_timestamp
days = times.dt.day.groupby([rows.household_id, times.dt.month], observed=True).min()
table = days.unstack(fill_value=0).reindex(columns=range(1, 13), fill_value=0)
out.mkdir(parents=True, exist_ok=True)
for periods, months in ((3, range(4, 7)), (6, range(7, 13))):
    with (out / f"journey-{periods}").open("w") as stream:
        for month in months:
            for values in table.itertuples(index=False, name=None):
                prior = values[: month - 1]
                if any(prior[-3:]):
                    first = next(i for i, day in enumerate(prior) if day)
                    print(
                        f"2017-{month:02}",
                        *prior[-3:],
                        *prior[first:],
                        values[month - 1],
                        file=stream,
                    )
