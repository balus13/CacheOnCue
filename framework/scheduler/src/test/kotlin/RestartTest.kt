package io.github.balus13.cacheoncue.scheduler

import io.github.balus13.cacheoncue.CacheOnCue
import io.github.balus13.cacheoncue.Preparation
import java.io.File
import java.nio.file.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

private val restartRules = mapOf("a" to SourcePolicy(1))

/** Child process exits after the external effect but before its result is checkpointed. */
object InterruptedWorker {
    @JvmStatic
    fun main(args: Array<String>) {
        val root = Path.of(args.single())
        val executor = Executor {
            Files.writeString(root.resolve("effect"), it.job.key)
            Runtime.getRuntime().halt(73)
            Outcome.SUCCESS
        }
        val queue = Scheduler(restartRules, executor, TestClock(), directory = root)
        queue.enqueue(listOf(task()))
        runBlocking { queue.tick() }
    }
}

class RestartTest {
    @Test
    fun unacknowledgedWorkIsReplayedAfterProcessExit() {
        val root = Files.createTempDirectory("cacheoncue-restart")
        val classes =
            listOf(
                InterruptedWorker::class.java,
                Scheduler::class.java,
                CacheOnCue::class.java,
                Preparation::class.java,
                Job::class.java,
                Unit::class.java,
            )
        val classpath =
            classes
                .map { File(it.protectionDomain.codeSource.location.toURI()) }
                .distinct()
                .joinToString(File.pathSeparator)
        val child =
            ProcessBuilder(
                    File(System.getProperty("java.home"), "bin/java").path,
                    "-cp",
                    classpath,
                    InterruptedWorker::class.java.name,
                    root.toString(),
                )
                .inheritIO()
                .start()
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS))
            assertEquals(73, child.exitValue())
            assertEquals(task().job.key, Files.readString(root.resolve("effect")))
            val executor = Executor { Outcome.SUCCESS }
            Scheduler(restartRules, executor, TestClock(), directory = root).use {
                assertEquals(1, runBlocking { it.tick() })
                assertEquals(1, it.metrics().succeeded)
            }
            Scheduler(restartRules, executor, TestClock(), directory = root).use {
                assertEquals(0, runBlocking { it.tick() })
            }
        } finally {
            child.destroyForcibly().waitFor()
            root.toFile().deleteRecursively()
        }
    }
}
