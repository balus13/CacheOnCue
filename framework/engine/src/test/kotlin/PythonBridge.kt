package io.github.balus13.cacheoncue.engine

import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Test-only clock inside the historical example's admission window. */
fun main(args: Array<String>) {
    val clock = Clock.fixed(Instant.parse("2024-05-15T00:00:01Z"), ZoneOffset.UTC)
    val config = EngineConfig("demo", "west", YearMonth.of(2024, 5), ZoneOffset.UTC, 10, 2, 500)
    val token = UUID.randomUUID().toString()
    EngineServer.start(PredictionEngine(config, clock), token, 0, 0).use { server ->
        val builder =
            if (args.singleOrNull() == "go") {
                ProcessBuilder(
                        java.io.File("build/go.test").absolutePath,
                        "-test.run=^TestJVM$",
                        "-test.v",
                    )
                    .apply {
                        directory(java.io.File("go"))
                        environment()["CACHEONCUE_TEST_PORT"] = server.httpPort.toString()
                    }
            } else if (args.singleOrNull() == "dotnet") {
                ProcessBuilder(
                    "dotnet",
                    "dotnet/Checks/bin/Release/net10.0/Checks.dll",
                    server.httpPort.toString(),
                )
            } else if (args.singleOrNull() == "typescript") {
                ProcessBuilder("node", "typescript/test/engine.mjs", server.httpPort.toString())
            } else {
                ProcessBuilder(
                    "python3",
                    "integration/python_engine.py",
                    server.httpPort.toString(),
                )
            }
        builder.environment()["CACHEONCUE_TOKEN"] = token
        val child = builder.inheritIO().start()
        try {
            check(child.waitFor(30, TimeUnit.SECONDS) && child.exitValue() == 0)
        } finally {
            if (child.isAlive) child.destroyForcibly()
        }
    }
}
