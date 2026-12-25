"""Create anonymous month histories in a temporary directory, never in the repository."""

from collections import defaultdict
from datetime import datetime, timezone
from hashlib import sha256
from io import BytesIO
from pathlib import Path
import sys
import os
from zipfile import ZipFile

source, archive, output = sys.argv[1:]
movie_year = {
    "movielens1999": 1999,
    "movielens2000": 2000,
    "movielens2001": 2001,
    "movielens2002": 2002,
    "movielens2003": 2003,
    "movielens2004": 2004,
    "movielens2005": 2005,
    "movielens2006": 2006,
    "movielens2008": 2008,
}.get(source, 2007)
if source in (
    "movielens1999",
    "movielens2000",
    "movielens2001",
    "movielens2002",
    "movielens2003",
    "movielens2004",
    "movielens2005",
    "movielens2006",
    "movielens2008",
):
    source = "movielens"
data = Path(archive).read_bytes()
print("INPUT", sys.argv[1], len(data), sha256(data).hexdigest())
events = defaultdict(dict)


def add(key, date):
    month = date.year * 12 + date.month - 1
    history = events[key]
    history[month] = min(date.day, history.get(month, 32))


with ZipFile(BytesIO(data)) as z:
    limits = 300_000_000 if source == "movielens" else 200_000_000
    if sum(f.file_size for f in z.infolist()) >= limits:
        raise ValueError("Dataset too large")
    pins = {
        "retail2010": "572e36277c2390fbfde10664750731e0a86f55e33470d91919085f0408e67bfb",
        "movielens": "813c411ccb6122564edfe752e7f80c4dcc5aa25fa94c93622f6877a7ba252862",
    }
    if source in pins and sha256(data).hexdigest() != pins[source]:
        raise ValueError("Unexpected dataset digest")
    if source in ("retail", "retail2010"):
        import openpyxl

        start = (2011 if source == "retail" else 2010) * 12 + 5
        book = openpyxl.load_workbook(
            BytesIO(
                z.read(next(p for p in z.namelist() if p.lower().endswith(".xlsx")))
            ),
            read_only=True,
            data_only=True,
        )
        sheet = book.active if source == "retail" else book["Year 2009-2010"]
        for invoice, _, _, qty, date, price, customer, *_ in sheet.iter_rows(
            min_row=2, values_only=True
        ):
            if (
                customer
                and date
                and qty
                and qty > 0
                and price
                and price > 0
                and not str(invoice).upper().startswith("C")
            ):
                add(int(customer), date)
        book.close()
    elif source == "movielens":
        start = movie_year * 12 + 5
        begin = datetime(movie_year - 3, 12, 1, tzinfo=timezone.utc).timestamp()
        end = datetime(movie_year, 12, 1, tzinfo=timezone.utc).timestamp()
        with z.open("ml-10M100K/ratings.dat") as stream:
            for line in stream:
                key, _, _, timestamp = line.split(b"::")
                stamp = int(timestamp)
                if begin <= stamp < end:
                    add(key, datetime.fromtimestamp(stamp, timezone.utc))
    elif source == "cdnow":
        start = 1998 * 12
        with z.open(max(z.infolist(), key=lambda f: f.file_size)) as stream:
            for line in stream:
                if not line.strip():
                    continue
                key, date, units, value = line.split()
                if int(units) > 0 and float(value) > 0:
                    add(key, datetime.strptime(date.decode(), "%Y%m%d"))
    else:
        raise ValueError(source)

assert len(events) > 1000
periods = int(os.environ.get("PERIODS", "6"))
assert periods in (3, 6)
if periods == 3:
    start -= 3
with open(output, "w") as out:
    for month in range(start, start + periods):
        for history in events.values():
            past = [history.get(m, 0) for m in range(month - 3, month)]
            if any(past):
                first = max(month - 24, min(history))
                personal = [history.get(m, 0) for m in range(first, month)]
                print(
                    f"{month // 12}-{month % 12 + 1:02d}",
                    *past,
                    *personal,
                    history.get(month, 0),
                    file=out,
                )
print("COHORT", sys.argv[1], len(events))
