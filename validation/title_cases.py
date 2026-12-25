"""Use only the first recorded outgoing title link per source community and month."""

from collections import defaultdict
from datetime import datetime
from hashlib import file_digest
from pathlib import Path
import sys

from snap_cases import write_cases

SHA = "b6ea49dcbc83f948b177b341cace8c37fb8f12fc1b0e18bbfd1ba4630b699893"


def prepare(path, out):
    with path.open("rb") as source:
        if file_digest(source, "sha256").hexdigest() != SHA:
            raise ValueError("Unexpected title link archive")
    start = 2016 * 12 + 6
    events = defaultdict(dict)
    with path.open(encoding="utf8") as source:
        if next(source).split("\t")[:4] != [
            "SOURCE_SUBREDDIT",
            "TARGET_SUBREDDIT",
            "POST_ID",
            "TIMESTAMP",
        ]:
            raise ValueError("Unexpected title link header")
        for line in source:
            key, _, _, timestamp, _ = line.split("\t", 4)
            day = datetime.fromisoformat(timestamp)
            month = day.year * 12 + day.month - 1
            if start - 27 <= month < start + 6:
                history = events[key]
                history[month] = min(history.get(month, 32), day.day)
    write_cases("titles", events, start, out)


if __name__ == "__main__":
    prepare(Path(sys.argv[1]), Path(sys.argv[2]))
