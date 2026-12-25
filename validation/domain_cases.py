"""Build anonymous inputs for the RC69 domain checks in a private folder."""

from collections import defaultdict
from datetime import datetime, timezone
from hashlib import sha256
from pathlib import Path
import gzip
import sys

from snap_cases import write_cases

PINS = {
    "houston": "3bf861b9d7cd48e507f78d500dab732c4e176f979bc20d5ec8f0588f270d37a7",
    "nyc23": "cc74170e67f453c58e10c3929eb0dae3e589f8699ff624ccc2b0161e32be8886",
    "flights": "30252b3d787e832c1f7c9cb5adf270ea595f54e5dcb1d96778463a58ff79e714",
    "alpha": "3a178611b9c2f39c9a0dc75936f28557317f1733319b49da4838232b3757cd76",
    "otc": "6424ac981dad3a019f697fc1b9fcd85c19d8d9f039797758e9ffb6fea100c373",
}


def prepare(name, archive, out):
    if sha256(archive.read_bytes()).hexdigest() != PINS[name]:
        raise ValueError("Unexpected archive")
    events = defaultdict(dict)

    def add(key, year, month, day):
        m = year * 12 + month - 1
        events[key][m] = min(day, events[key].get(m, 32))

    if name in ("flights", "houston", "nyc23"):
        import pyreadr

        rows = pyreadr.read_r(str(archive))[
            "hflights" if name == "houston" else "flights"
        ]
        rows = rows.rename(
            columns={
                "TailNum": "tailnum",
                "Year": "year",
                "Month": "month",
                "DayofMonth": "day",
                "DepTime": "dep_time",
            }
        )
        fields = ["tailnum", "year", "month", "day", "dep_time"]
        for key, y, m, d, _ in rows[fields].dropna().itertuples(index=False, name=None):
            if key.strip() and (
                name == "flights" or key.strip() not in ("NA", "N/A", "0")
            ):
                add(key, int(y), int(m), int(d))
        start = {"flights": 2013, "houston": 2011, "nyc23": 2023}[name] * 12 + 6
    else:
        with gzip.open(archive, "rt") as source:
            for line in source:
                key, _, _, timestamp = line.split(",")
                date = datetime.fromtimestamp(float(timestamp), timezone.utc)
                add(key, date.year, date.month, date.day)
        start = 2014 * 12
    write_cases(name, events, start, out)


if __name__ == "__main__":
    prepare(sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3]))
