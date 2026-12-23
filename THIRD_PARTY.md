# Third-party components

[Dependency inventory](docs/dependencies.json) lists Maven coordinates, POM declarations and artifact hashes. The build downloads Kotlin 2.1.21 compiler and runtime components, Kotlin reflection, coroutines, annotations and trove4j. The integration setup downloads PostgreSQL JDBC 42.7.12, embedded PostgreSQL binaries 16.6.0 and the embedded Redis wrapper 1.4.3.

The source archive omits these downloaded dependencies. The wrappers and the server binaries inside them can carry different terms. Review each component before redistributing it. For research replay, install NumPy separately. [Compiler checksums](checksums) and [integration checksums](integration/pins) cover the downloads used by the build scripts.

The development build includes the Gradle 8.12.1 wrapper under the Apache License 2.0.
Its [published wrapper hash](https://downloads.gradle.org/distributions/gradle-8.12.1-wrapper.jar.sha256) is checked before CI execution.
The separate Gradle distribution is verified using the checksum in gradle-wrapper.properties.
Gradle resolves Kotlin 2.1.21 and kotlinx-coroutines 1.8.0 from Maven Central.
JUnit 4.13.2 and kotlinx-coroutines-test 1.8.0 are used for testing.
The reference dependency inventory above covers the shell build only.

The optional observability module uses Micrometer Core 1.15.12 and OpenTelemetry API
1.67.0. The example and tests use Micrometer Registry Prometheus 1.15.12 and tests
use OpenTelemetry SDK Testing 1.67.0. Gradle resolves these from Maven Central.
No Grafana or Prometheus server binaries are included in the source distribution.

The optional Prediction Engine resolves gRPC Java 1.80.0, including the shaded Netty transport, and Protobuf Java and JSON utilities 4.34.1. The build uses protobuf-gradle-plugin 0.9.5, protoc 4.34.1, protoc-gen-grpc-java 1.80.0 and the compile-only javax.annotation API 1.3.2. Generated classes are built from the included service schema.

The Python SDK has no third-party runtime dependencies in its base installation. The optional FastAPI and Jupyter dependencies are declared in [pyproject.toml](python/pyproject.toml). The source archive does not bundle those packages.

The Node SDK uses built-in modules at runtime. The [SDK manifest](typescript/package.json) lists TypeScript and Node typings for development. The separate [NestJS demo](examples/nestjs/package.json) uses NestJS, reflect-metadata and RxJS. npm dependencies are not bundled in the source archive.

The .NET SDK and its consumers rely on .NET 10 and the ASP.NET Core shared framework. No third-party NuGet packages are required.

The isolated comparison uses Caffeine 3.2.0 and Guava 33.4.8-jre (Apache-2.0). These dependencies are not part of any SDK.

JMH 1.37 and its annotation processor are isolated profiling dependencies. No JMH classes are included in the SDK packages.

External validation uses openpyxl 3.1.5 and et-xmlfile 2.0.0 in a temporary environment. UCI and CDNOW records are downloaded separately for research and are not included in packages. See [data sources and attribution](validation/README.md).

The optional private read benchmark uses Caffeine 3.2.0, Guava 33.4.8-jre, Lettuce 6.5.5.RELEASE and a local Redis 7.4.2 container. They are built or fetched by the benchmark only. No benchmark binaries or server images are redistributed.
