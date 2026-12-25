"""Optional local scheduler. Call with CSV path, registry directory and interval in seconds."""

from retrain import read, train
import time, sys, pathlib


def tick(path, root):
    parts = read(path)
    if not (root / str(max(parts))).exists():
        print(train(parts, root), flush=True)


if __name__ == "__main__":
    interval = int(sys.argv[3])
    if interval < 60:
        raise ValueError("Use an interval of at least one minute")
    while True:
        tick(sys.argv[1], pathlib.Path(sys.argv[2]))
        time.sleep(interval)
