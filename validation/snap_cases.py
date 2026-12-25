"""Prepare local anonymous monthly cases from pinned SNAP interaction streams."""

from collections import defaultdict
from datetime import datetime, timezone
from hashlib import sha256
from pathlib import Path
import gzip
import sys

sources = {
    "stack": (
        "sx-stackoverflow",
        2015,
        0,
        "fc04264de1652bbf91c10eb8ec2465df082fc0aec2012e5f4a8edc6400f0d7a3",
    ),
    "wiki": (
        "wiki-talk-temporal",
        2007,
        0,
        "2053b1f5bb3c46320f8e4da91aa6d7d79ec8d78e2c8cc99cede609c0c375f33e",
    ),
    "superuser": (
        "sx-superuser",
        2015,
        0,
        "35367fa1357d28ba92b06f75a2616cdf983e0c5b70b9560f36440e39648cc928",
    ),
    "ubuntu": (
        "sx-askubuntu",
        2015,
        0,
        "54af4be03bf77030e8894e445679c4e20614f0b82d68fc8cb49431f70e07a0f6",
    ),
    "email": (
        "email-Eu-core-temporal",
        2001,
        978307200,
        "f6cc93249978e59d1aba111b55ea10ec553917419a3be1210012b5db3580efa6",
    ),
    "math": (
        "sx-mathoverflow",
        2015,
        0,
        "cdc635fda76dab06ab02ca242563fa333bb83d096571342ef0326d85ff0c04da",
    ),
}


def prepare(dataset, archive, out):
    extra = dataset in ("stack-extra", "stack5")
    name, year, offset, digest = sources["stack" if extra else dataset]
    with archive.open("rb") as source:
        checksum = sha256()
        for block in iter(lambda: source.read(1048576), b""):
            checksum.update(block)
        actual = checksum.hexdigest()
    if actual != digest:
        raise ValueError("Unexpected SNAP archive: " + name)
    start = year * 12 + {"email": 11, "wiki": 6}.get(dataset, 8)
    panels = (5,) if dataset == "stack5" else range(1, 5) if extra else (0,)
    groups = {i: defaultdict(dict) for i in panels}
    with gzip.open(archive, "rt") as stream:
        for line in stream:
            key, _, timestamp = line.split()
            panel = 0
            if extra or dataset == "stack":
                sender = int(key)
                panel = sender % 50
                if sender <= 0 or panel not in groups:
                    continue
            date = datetime.fromtimestamp(int(timestamp) + offset, timezone.utc)
            month = date.year * 12 + date.month - 1
            if start - 27 <= month < start + 6:
                history = groups[panel][key]
                history[month] = min(date.day, history.get(month, 32))
    for panel, events in groups.items():
        write_cases(f"stack{panel}" if extra else dataset, events, start, out)


def write_cases(dataset, events, start, out):
    observed = {m for history in events.values() for m in history}
    if not set(range(start - 6, start + 6)) <= observed:
        raise ValueError("Missing source months in warmup or evaluation")
    out.mkdir(parents=True, exist_ok=True)
    for count, begin in ((3, start - 3), (6, start)):
        with (out / f"{dataset}-{count}").open("w") as target:
            for m in range(begin, begin + count):
                for history in events.values():
                    recent = [history.get(i, 0) for i in range(m - 3, m)]
                    if not any(recent):
                        continue
                    days = [
                        history.get(i, 0) for i in range(max(m - 24, min(history)), m)
                    ]
                    print(
                        f"{m // 12}-{m % 12 + 1:02}",
                        *recent,
                        *days,
                        history.get(m, 0),
                        file=target,
                    )


if __name__ == "__main__":
    dataset, archive, out = sys.argv[1:]
    prepare(dataset, Path(archive), Path(out))
