"""Run an uninterrupted recovery trial and preserve the previous log on restart."""

import os
from pathlib import Path
import subprocess
import sys
import time
import trial_identity

root = Path(__file__).resolve().parents[1]
os.chdir(root)
cycles = int(os.getenv("CACHEONCUE_SOAK_CYCLES", "720"))
if not 1 <= cycles <= 2160:
    raise ValueError("Invalid cycle count")
os.environ["CACHEONCUE_SOAK_CYCLES"] = str(cycles)
directory = Path("build")
directory.mkdir(exist_ok=True)
status = directory / "soak.status"


def record(state):
    temp = status.with_suffix(".tmp")
    temp.write_text(
        f"{state} cycles={cycles} pid={os.getpid()} utc_epoch={int(time.time())}\n"
    )
    temp.replace(status)


if __name__ == "__main__":
    if (
        (directory / "stack.csv").exists()
        or status.exists()
        or (directory / "trial.json").exists()
    ):
        raise SystemExit("Preserve the existing trial and run in a fresh checkout")
    status.touch(exist_ok=False)
    record("started")
    try:
        initial = trial_identity.identify(root)
        start = time.monotonic_ns()
        subprocess.run([sys.executable, "integration/probe.py", "--soak"], check=True)
        elapsed = time.monotonic_ns() - start
        subprocess.run([sys.executable, "integration/verify_soak.py"], check=True)
        trial_identity.save(root, initial, cycles, elapsed)
    except BaseException:
        record("failed")
        raise
    record("verified")
