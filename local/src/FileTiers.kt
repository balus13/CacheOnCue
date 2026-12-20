package example.cacheoncue.local

import example.cacheoncue.*
import java.io.*
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.*
import java.nio.file.StandardOpenOption.*
import java.time.Instant
import java.util.zip.CRC32

private data class Entry(
    val version: Version,
    val bill: Bill?,
    val jobs: Set<String>,
    val pending: Boolean,
)

internal fun DataOutputStream.key(k: AccountKey) {
    writeUTF(k.tenantId)
    writeUTF(k.billingId)
    writeUTF(k.accountId)
    writeUTF(k.scopeId)
    writeInt(k.schemaVersion)
}

internal fun DataInputStream.key() =
    AccountKey(readUTF(), readUTF(), readUTF(), readUTF(), readInt())

private fun DataOutputStream.strings(values: Collection<String>) {
    writeInt(values.size)
    values.forEach { writeUTF(it) }
}

private fun DataInputStream.strings() =
    List(readInt().also { require(it in 0..available() / 2) }) { readUTF() }

private fun DataOutputStream.value(b: Bill) {
    writeUTF(b.observedAt.toString())
    writeUTF(b.verifiedAt.toString())
    writeBoolean(b.sourceVersion != null)
    b.sourceVersion?.let { writeUTF(it) }
    writeLong(b.data.minor)
    writeUTF(b.data.currency)
    strings(b.data.services)
    strings(b.data.tariffs)
}

private fun DataInputStream.value(k: AccountKey, v: Version): Bill {
    val at = Instant.parse(readUTF())
    val verified = Instant.parse(readUTF())
    val source = if (readBoolean()) readUTF() else null
    return Snapshot(
        k,
        BillingView(readLong(), readUTF(), strings(), strings()),
        v,
        at,
        verified,
        source,
    )
}

private fun bytes(write: DataOutputStream.() -> Unit): ByteArray {
    val buf = ByteArrayOutputStream()
    DataOutputStream(buf).use { it.write() }
    return buf.toByteArray()
}

private const val MAGIC = 0x44430101

private fun encode(entries: Map<AccountKey, Entry>) = bytes {
    writeInt(MAGIC)
    writeInt(entries.size)
    entries.forEach { (k, e) ->
        key(k)
        writeLong(e.version.generation)
        writeLong(e.version.revision)
        writeBoolean(e.bill != null)
        e.bill?.let { value(it) }
        strings(e.jobs)
        writeBoolean(e.pending)
    }
}

private fun restore(file: Path): Map<AccountKey, Entry> {
    if (Files.notExists(file)) return emptyMap()
    val raw = Files.readAllBytes(file)
    require(raw.size >= 16)
    val crc = CRC32().apply { update(raw, 0, raw.size - 8) }
    DataInputStream(raw.inputStream()).use { input ->
        require(input.readInt() == MAGIC)
        val entries = linkedMapOf<AccountKey, Entry>()
        repeat(input.readInt().also { require(it >= 0) }) {
            val k = input.key()
            val v = Version(input.readLong(), input.readLong())
            val b = if (input.readBoolean()) input.value(k, v) else null
            entries[k] = Entry(v, b, input.strings().toSet(), input.readBoolean())
        }
        require(input.readLong() == crc.value && input.available() == 0) { "Invalid checkpoint" }
        return entries
    }
}

class FileTiers(internal val dir: Path, val capacity: Long) : Tiers, Closeable {
    companion object {
        // Fixed model overhead of 64 bytes, plus two version counters.
        fun weight(b: Bill) =
            80L +
                bytes {
                        key(b.key)
                        value(b)
                    }
                    .size
    }

    private val file = dir.resolve("state.bin")
    private val channel: FileChannel
    private var state: Map<AccountKey, Entry> = emptyMap()
    private val evicted = mutableMapOf<AccountKey, Version>()

    @Synchronized override fun consumeEviction(bill: Bill) = evicted.remove(bill.key, bill.version)

    private val lru = LinkedHashMap<AccountKey, Bill>(16, 0.75f, true)
    @get:Synchronized
    var used = 0L
        private set

    init {
        require(capacity >= 0)
        Files.createDirectories(dir)
        channel = FileChannel.open(dir.resolve("owner.lock"), CREATE, WRITE)
        try {
            val lock =
                try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }
            check(lock != null) { "Store already in use" }
            state = restore(file)
            sync()
        } catch (e: Throwable) {
            channel.close()
            throw e
        }
    }

    private fun save(entries: Map<AccountKey, Entry>) {
        check(channel.isOpen)
        val tmp = dir.resolve("state.tmp")
        val data = encode(entries)
        FileOutputStream(tmp.toFile()).use { out ->
            out.write(data)
            DataOutputStream(out).writeLong(CRC32().apply { update(data) }.value)
            out.fd.sync()
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        state = entries
    }

    private fun remove(k: AccountKey) {
        lru.remove(k)?.let { used -= weight(it) }
    }

    private fun admit(b: Bill) {
        remove(b.key)
        val size = weight(b)
        if (size > capacity) return
        while (used > capacity - size) {
            val oldest = lru.entries.first()
            evicted[oldest.key] = oldest.value.version
            remove(oldest.key)
        }
        lru[b.key] = b
        used += size
    }

    @Synchronized
    fun sync() {
        check(channel.isOpen)
        val pending = state.filterValues { it.pending }
        if (pending.isEmpty()) return
        pending.values.forEach { admit(checkNotNull(it.bill)) }
        save(state + pending.mapValues { it.value.copy(pending = false) })
    }

    @Synchronized
    override fun version(key: AccountKey): Version {
        check(channel.isOpen)
        return state[key]?.version ?: Version(0, 0)
    }

    @Synchronized
    override fun hot(key: AccountKey): Bill? {
        check(channel.isOpen)
        return lru[key]?.takeIf { it.version == version(key) }
    }

    @Synchronized
    override fun durable(key: AccountKey): Bill? {
        check(channel.isOpen)
        return state[key]?.bill
    }

    @Synchronized
    override fun commit(bill: Bill, expected: Version, job: String?): Ack {
        val result = stage(bill, expected, job)
        if (result == Ack.APPLIED) sync()
        return result
    }

    // The persistent outbox and the value become visible in the same atomic rename.
    @Synchronized
    fun stage(b: Bill, expected: Version, job: String? = null, promote: Boolean = true): Ack {
        check(channel.isOpen)
        val k = b.key
        val old = state[k]
        val jobs = old?.jobs.orEmpty()
        require(job == null || !job.startsWith("event:"))
        if (job != null && job in jobs) return Ack.DUPLICATE
        if (version(k) != expected || b.version != expected.next()) return Ack.SUPERSEDED
        if (
            old?.bill != null &&
                (b.observedAt < old.bill.observedAt || b.verifiedAt < old.bill.verifiedAt)
        )
            return Ack.SUPERSEDED
        save(state + (k to Entry(b.version, b, if (job == null) jobs else jobs + job, promote)))
        evicted.remove(k)
        remove(k)
        return Ack.APPLIED
    }

    @Synchronized
    fun completed(k: AccountKey, job: String): Boolean {
        check(channel.isOpen)
        return job in state[k]?.jobs.orEmpty()
    }

    @Synchronized
    fun invalidate(k: AccountKey, id: String): Ack {
        check(channel.isOpen)
        val jobs = state[k]?.jobs.orEmpty()
        val tag = "event:$id"
        if (tag in jobs) return Ack.DUPLICATE
        save(state + (k to Entry(version(k).invalidate(), null, jobs + tag, false)))
        evicted.remove(k)
        remove(k)
        return Ack.APPLIED
    }

    @Synchronized
    override fun publishIfCurrent(bill: Bill, deviceCopy: Boolean, action: () -> Unit): Boolean {
        val current = version(bill.key)
        if (deviceCopy) {
            if (state.containsKey(bill.key) || bill.version.generation != 0L) return false
        } else if (current != bill.version) return false
        action()
        return true
    }

    @Synchronized
    override fun close() {
        channel.close()
    }
}
