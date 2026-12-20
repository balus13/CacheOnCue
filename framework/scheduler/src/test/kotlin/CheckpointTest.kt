package io.github.balus13.cacheoncue.scheduler

import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

class CheckpointTest {
    private val root = Files.createTempDirectory("cacheoncue-test")
    private val clock = TestClock()
    private val rules = mapOf("a" to SourcePolicy(1))

    private fun open(executor: Executor = Executor { Outcome.SUCCESS }) =
        Scheduler(rules, executor, clock, directory = root)

    @After
    fun cleanup() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun retryAndCooldownSurviveRestart() = runTest {
        open(Executor { Outcome.OVERLOADED }).use {
            it.enqueue(listOf(task()))
            it.tick()
        }
        open().use {
            assertEquals(Instant.ofEpochSecond(60), it.pausedUntil("a"))
            assertEquals(1, it.entry(task())!!.attempts)
            clock.advance(59)
            assertEquals(0, it.tick())
            clock.advance(1)
            assertEquals(1, it.tick())
        }
        open().use {
            assertEquals(0, it.enqueue(listOf(task())))
            assertEquals(0, it.tick())
            assertEquals(1, it.metrics().succeeded)
            assertEquals(2L, it.metrics().attempts)
            assertEquals(1L, it.metrics().overloads)
        }
    }

    @Test
    fun cancelledWorkerLeavesJobEligibleForReplay() = runTest {
        val started = CompletableDeferred<Unit>()
        open(
                Executor {
                    started.complete(Unit)
                    awaitCancellation()
                }
            )
            .use { queue ->
                queue.enqueue(listOf(task()))
                val worker = launch { queue.tick() }
                started.await()
                worker.cancelAndJoin()
                assertEquals(0, queue.metrics().running)
                assertEquals(1, queue.metrics().waiting)
            }
        open().use { assertEquals(1, it.tick()) }
    }

    @Test
    fun competingOwnerRejectedAndUnknownSourceCannotBeSilentlyDropped() {
        open().use {
            it.enqueue(listOf(task()))
            assertThrows(java.nio.channels.OverlappingFileLockException::class.java) { open() }
        }
        assertThrows(IllegalArgumentException::class.java) {
            Scheduler(
                mapOf("b" to SourcePolicy()),
                Executor { Outcome.SUCCESS },
                clock,
                directory = root,
            )
        }
        open().use { assertEquals(1, it.metrics().waiting) }
    }

    @Test
    fun damagedCheckpointNeverStartsAnEmptyQueue() {
        open().use { it.enqueue(listOf(task())) }
        val path = root.resolve("queue.bin")
        val good = Files.readAllBytes(path)
        val damaged = good.clone()
        damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
        Files.write(path, damaged)
        assertThrows(IllegalArgumentException::class.java) { open() }
        Files.write(path, good.copyOf(5))
        assertThrows(java.io.EOFException::class.java) { open() }
        Files.write(path, good)
        open().use { assertEquals(1, it.metrics().waiting) }
    }

    @Test
    fun failedReplacementDoesNotCommitInMemory() {
        open().use {
            Files.createDirectory(root.resolve("queue.bin"))
            assertThrows(java.io.IOException::class.java) { it.enqueue(listOf(task())) }
            assertEquals(0, it.metrics().waiting)
            Files.delete(root.resolve("queue.bin"))
            assertEquals(1, it.enqueue(listOf(task())))
        }
    }
}
