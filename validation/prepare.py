"""Create anonymous month histories in a temporary directory, never in the repository."""
from collections import defaultdict
from datetime import datetime
from hashlib import sha256
from io import BytesIO
from pathlib import Path
import sys
import os
from zipfile import ZipFile

source, archive, output = sys.argv[1:]
data = Path(archive).read_bytes()
print("INPUT", source, len(data), sha256(data).hexdigest())
events = defaultdict(dict)

def add(key, date):
    month = date.year * 12 + date.month - 1
    history = events[key]
    history[month] = min(date.day, history.get(month, 32))

with ZipFile(BytesIO(data)) as z:
    assert sum(f.file_size for f in z.infolist()) < 200_000_000
    if source == "retail":
        import openpyxl
        start = 2011 * 12 + 5
        book = openpyxl.load_workbook(BytesIO(z.read(next(p for p in z.namelist() if p.lower().endswith(".xlsx")))),
                                      read_only=True, data_only=True)
        for invoice, _, _, qty, date, price, customer, *_ in book.active.iter_rows(min_row=2, values_only=True):
            if customer and date and qty and qty > 0 and price and price > 0 and not str(invoice).upper().startswith("C"):
                add(int(customer), date)
        book.close()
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
    for month in range(start, start+periods):
        for history in events.values():
            past = [history.get(m, 0) for m in range(month-3, month)]
            if any(past):
                print(f"{month//12}-{month%12+1:02d}", *past, history.get(month, 0), file=out)
print("COHORT", source, len(events))
