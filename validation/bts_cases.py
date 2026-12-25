"""Extract anonymous monthly local departure events from pinned BTS archives."""

from collections import defaultdict
import csv
from hashlib import sha256
from io import TextIOWrapper
from pathlib import Path
import sys
from zipfile import ZipFile

from snap_cases import write_cases


def prepare(folder, out):
    pins = Path(__file__).with_name("bts-pins.txt").read_text().splitlines()
    if len(pins) != 12:
        raise ValueError("Expected twelve archives")
    panels = {name: defaultdict(dict) for name in ("ATL", "DEN")}
    for month, pin in enumerate(pins, 1):
        digest, name = pin.split()
        archive = folder / f"{month}.zip"
        if name != archive.name or sha256(archive.read_bytes()).hexdigest() != digest:
            raise ValueError("Unexpected archive for month " + str(month))
        with ZipFile(archive) as source:
            (member,) = [f for f in source.namelist() if f.endswith(".csv")]
            with (
                source.open(member) as fp,
                TextIOWrapper(fp, encoding="utf-8-sig", newline="") as stream,
            ):
                rows = csv.reader(stream)
                header = next(rows)
                if [header[i] for i in (0, 2, 3, 9, 14, 30)] != [
                    "Year",
                    "Month",
                    "DayofMonth",
                    "Tail_Number",
                    "Origin",
                    "DepTime",
                ]:
                    raise ValueError("Unexpected schema")
                for row in rows:
                    if row[14] not in panels or not row[30].strip():
                        continue
                    tail = row[9].strip()
                    if tail in ("", "NA", "N/A", "0"):
                        continue
                    if int(row[0]) != 2019 or int(row[2]) != month:
                        raise ValueError("Unexpected service date")
                    history = panels[row[14]][tail]
                    key = 2019 * 12 + month - 1
                    history[key] = min(history.get(key, 32), int(row[3]))
    for airport, events in panels.items():
        write_cases(airport.lower(), events, 2019 * 12 + 6, out)


if __name__ == "__main__":
    prepare(Path(sys.argv[1]), Path(sys.argv[2]))
