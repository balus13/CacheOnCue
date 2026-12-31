# 3.0.1 on Apple Silicon

Use a regular account in a native arm64 Terminal with Git, Xcode command
line tools and Homebrew. Check out the reviewed 3.0.1 revision in a separate clone. The launcher
extracts the exact 3.0.1 commit into a new private directory under your home
folder. It ignores local changes and never starts a GitHub runner.

```bash
brew install openjdk@21 python@3.12 postgresql@16 redis
bash scripts/verify-macos.sh --check
bash scripts/verify-macos.sh --smoke
```

Homebrew installation is a separate one-time step. You do not need to start
any Homebrew services. The smoke test exercises the pinned JVM prediction
tests, checks the stored forecast tables, builds the Boot 4 example and runs
one cycle per reuse mode (12 intervals, 9,000 reads). Allow at least two
minutes plus build and download time. The harness starts temporary databases
on loopback. It does not use existing database credentials. Gradle tasks named
publish write to the local build/repository directory.

After a successful smoke test run the long trial separately:

```bash
bash scripts/verify-macos.sh --day
```

Keep the laptop plugged in with the lid open and Terminal running. Avoid
reboots, sleep, concurrent benchmarks and heavy workloads. Caffeinate inhibits
idle sleep during execution. The trial runs 720 cycles per reuse mode with
8,640 measured intervals and 6,480,000 requests. Allow more than 24 hours.
An interrupted run is incomplete. Restart in a fresh directory by running
the same command. Never merge partial measurements.

Each run prints its own path. Keep report.log, status, build/soak.status,
build/stack.csv, build/trial.json and stack.sha256. The day passes only if status says
`verified --day`. From that directory you can repeat the checks:

```bash
shasum -a 256 -c stack.sha256
CACHEONCUE_SOAK_CYCLES=720 "$(brew --prefix python@3.12)/bin/python3.12" integration/verify_soak.py
"$(brew --prefix python@3.12)/bin/python3.12" integration/analyze_trial.py . --require-day
```

Optional separate checks:

- `bash scripts/verify-macos.sh --notebook` uses a fresh Python environment,
  the installed SDK tests and the Jupyter tutorial with a separate kernel.
- `bash scripts/verify-macos.sh --compose` requires Docker Compose v2 and
  an active local Docker engine. Reserve port 18080. The fixture creates a
  unique Compose project and removes its own containers and volumes on exit.

Record the OS and database versions alongside results. Local measurements
use Homebrew executables and are distinct from the Linux x64 baseline. This
launcher does not run Kubernetes, the full multi-SDK matrix or hosted CI.

Keep earlier runs intact. Finish the active run before starting another load test on the
same machine. Earlier logs are historical evidence only. For independent comparison
run the 3.0.1 analyzer from a trusted 3.0.1 checkout with the matching demo
installed and supply the trial directory instead of a dot. Keep the installation
for comparison. File hashes detect differences but do not attest the machine.

## One-command suite

Finish older load trials first. In a clean private checkout at the intended
commit, install the prerequisites above and start Docker Desktop. Keep the
computer powered, awake and connected for more than 24 hours. Reserve 18080.

```bash
"$(brew --prefix python@3.12)/bin/python3.12" scripts/mac_suite.py --run
```

The suite prints a private directory under HOME. It runs smoke, notebook,
Compose and day serially. A failed smoke check blocks the day. Other failures
are recorded and allow independent stages to continue. Each run creates
fresh directories. Do not switch revisions. The suite writes summary.json
atomically and keeps private logs. An interruption leaves a partial report.

To check the result again on the same Mac, from the original trusted checkout:

```bash
"$(brew --prefix python@3.12)/bin/python3.12" scripts/mac_suite.py --review /path/to/suite
```

Keep the four original trial directories in place. Review reads local evidence
only. It rejects missing stages, stale revisions, failed recoveries, changed
log digests and invalid load reports. The gate assumes a trusted machine and
is not a signed attestation. Even success covers macOS only. It cannot clear
Kubernetes, hosted CI, advisory or publication requirements.
