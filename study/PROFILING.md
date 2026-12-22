# JVM profiling

Use JDK 21, Python 3 and a full checkout. Run bash study/profile.sh from the repository root. The temporary consumer compiles JMH 1.37 against the local Java facade backed by the Kotlin runtime. No benchmark dependency ships in an SDK.

The timed pass uses one thread, a single warm key, a trivial counter source, two forks, four one-second warmups and five one-second measured iterations per fork. The GC profiler reports allocation per operation. JMH_RESULT fields are operation, ns/op, JMH error in ns/op and B/op. The independent JFR pass includes startup and warmup. Sample counts are diagnostic, not exact CPU or heap totals. A parked thread is not necessarily a bottleneck. Recordings and raw JSON stay in build/profile on the host.
