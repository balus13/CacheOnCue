package io.github.balus13.cacheoncue.scheduler

import io.github.balus13.cacheoncue.*
import java.io.*
import java.nio.channels.FileChannel
import java.nio.file.*
import java.nio.file.StandardCopyOption.*
import java.nio.file.StandardOpenOption.*
import java.time.Instant
import java.util.zip.*

/** A single writer owns the directory. A partial temporary file is never a checkpoint. */
internal class Checkpoint(directory: Path) : AutoCloseable {
    private val root = Files.createDirectories(directory)
    private val path = root.resolve("queue.bin")
    private val channel = FileChannel.open(root.resolve("owner.lock"), CREATE, WRITE)

    init {
        try {
            checkNotNull(channel.tryLock()) { "Queue already open" }
        } catch (failure: Throwable) {
            channel.close()
            throw failure
        }
    }

    override fun close() = channel.close()

    private fun DataOutputStream.instant(value: Instant) {
        writeLong(value.epochSecond)
        writeInt(value.nano)
    }

    private fun DataInputStream.instant() = Instant.ofEpochSecond(readLong(), readInt().toLong())

    fun save(state: State) {
        val temp = Files.createTempFile(root, "checkpoint-", ".tmp")
        try {
            FileOutputStream(temp.toFile()).use { file ->
                val crc = CRC32()
                val out = DataOutputStream(CheckedOutputStream(BufferedOutputStream(file), crc))
                with(out) {
                    writeUTF("CacheOnCue/queue/1")
                    writeLong(state.overloads)
                    writeLong(state.duplicates)
                    writeInt(state.pauses.size)
                    for ((source, until) in state.pauses) {
                        writeUTF(source)
                        instant(until)
                    }
                    writeInt(state.entries.size)
                    for ((work, entry) in state.entries) {
                        writeUTF(work.source)
                        writeUTF(work.job.key)
                        writeUTF(work.job.tier.name)
                        instant(work.job.due)
                        instant(work.job.deadline)
                        instant(entry.next)
                        writeInt(entry.attempts)
                        writeUTF(entry.status.name)
                    }
                    writeLong(crc.value)
                    flush()
                }
                file.fd.sync()
            }
            Files.move(temp, path, REPLACE_EXISTING, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun load(capacity: Int, sources: Set<String>): State {
        if (Files.notExists(path)) return State()
        val crc = CRC32()
        return DataInputStream(
                CheckedInputStream(BufferedInputStream(Files.newInputStream(path)), crc)
            )
            .use {
                with(it) {
                    require(readUTF() == "CacheOnCue/queue/1")
                    val overloads = readLong()
                    val duplicates = readLong()
                    require(overloads >= 0 && duplicates >= 0)
                    val pauses = mutableMapOf<String, Instant>()
                    repeat(readInt().also { count -> require(count in 0..sources.size) }) {
                        val source = readUTF()
                        require(source in sources && pauses.put(source, instant()) == null)
                    }
                    val entries = linkedMapOf<Work, Entry>()
                    repeat(readInt().also { count -> require(count in 0..capacity) }) {
                        val source = readUTF()
                        require(source in sources)
                        val work =
                            Work(
                                source,
                                Preparation(
                                    readUTF(),
                                    Tier.valueOf(readUTF()),
                                    instant(),
                                    instant(),
                                ),
                            )
                        val entry = Entry(work, instant(), readInt(), Status.valueOf(readUTF()))
                        require(entries.put(work, entry) == null)
                    }
                    val expected = crc.value
                    require(readLong() == expected && read() == -1) { "Invalid queue checkpoint" }
                    State(entries, pauses, overloads, duplicates)
                }
            }
    }
}
