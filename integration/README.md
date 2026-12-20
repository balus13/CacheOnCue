# Storage integration checks

After the local build, run `bash integration/run.sh setup`, then `bash integration/run.sh` as an unprivileged user on Linux x86-64. The setup extracts pinned test binaries. Keep the test isolated. Each run generates temporary credentials and uses loopback ports.

Two JVMs exercise a shared store. The test terminates one process after a durable commit, checks replay and repair, races a payment against an old reply, waits for hot expiration, tests concurrent writers and restarts both servers. The strict bypass check forces a source read despite cached state. The fixture source returns unavailable.

The temporary directories are removed on normal exit. If a run is interrupted, check for remaining test processes before repeating it. A single repair observation is diagnostic and has no service-level meaning.
