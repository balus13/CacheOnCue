# Third-party components

[Dependency inventory](docs/dependencies.json) lists Maven coordinates, POM declarations and artifact hashes. The build downloads Kotlin 2.1.21 compiler and runtime components, Kotlin reflection, coroutines, annotations and trove4j. The integration setup downloads PostgreSQL JDBC 42.7.8, embedded PostgreSQL binaries 16.6.0 and the embedded Redis wrapper 1.4.3.

The source archive omits these downloaded dependencies. The wrappers and the server binaries inside them can carry different terms. Review each component before redistributing it. For research replay, install NumPy separately. [Compiler checksums](checksums) and [integration checksums](integration/pins) cover the downloads used by the build scripts.
