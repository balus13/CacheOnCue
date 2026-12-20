package example.cacheoncue.integration

import example.cacheoncue.*
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.sql.*
import java.time.Instant
import java.util.Base64

private fun pack(block: DataOutputStream.() -> Unit): String {
    val buffer = ByteArrayOutputStream()
    DataOutputStream(buffer).use(block)
    return Base64.getEncoder().encodeToString(buffer.toByteArray())
}

private fun keyId(k: AccountKey) = pack {
    writeUTF(k.tenantId)
    writeUTF(k.billingId)
    writeUTF(k.accountId)
    writeUTF(k.scopeId)
    writeInt(k.schemaVersion)
}

private fun encode(b: Bill) = pack {
    writeUTF(b.observedAt.toString())
    writeUTF(b.verifiedAt.toString())
    writeBoolean(b.sourceVersion != null)
    b.sourceVersion?.let { writeUTF(it) }
    writeLong(b.data.minor)
    writeUTF(b.data.currency)
    for (fields in listOf(b.data.services, b.data.tariffs)) {
        writeInt(fields.size)
        fields.forEach { writeUTF(it) }
    }
}

private fun decode(k: AccountKey, v: Version, payload: String): Bill =
    DataInputStream(Base64.getDecoder().decode(payload).inputStream()).use { input ->
        val observed = Instant.parse(input.readUTF())
        val verified = Instant.parse(input.readUTF())
        val source = if (input.readBoolean()) input.readUTF() else null
        fun fields() =
            List(input.readInt().also { require(it in 0..input.available() / 2) }) {
                input.readUTF()
            }
        val value = BillingView(input.readLong(), input.readUTF(), fields(), fields())
        check(input.available() == 0)
        Snapshot(k, value, v, observed, verified, source)
    }

// RESP2 subset for the isolated demo. All arguments are ASCII.
class LocalRedis(private val port: Int, private val password: String) {
    fun command(vararg args: String): String? =
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 300)
            socket.soTimeout = 400
            val input = socket.getInputStream().buffered()
            val output = socket.getOutputStream().buffered()
            fun line(): String {
                val text = StringBuilder()
                while (text.length < 1024) {
                    val c = input.read()
                    if (c < 0) throw EOFException()
                    if (c == 13 && input.read() == 10) return text.toString()
                    text.append(c.toChar())
                }
                throw IOException("Bad RESP line")
            }
            fun send(vararg fields: String): String? {
                output.write(("*" + fields.size + "\r\n").toByteArray())
                fields.forEach { field ->
                    val value = field.toByteArray()
                    output.write(("$" + value.size + "\r\n").toByteArray())
                    output.write(value)
                    output.write(13)
                    output.write(10)
                }
                output.flush()
                val head = line()
                when (head.firstOrNull()) {
                    '+',
                    ':' -> return head.drop(1)
                    '$' -> {
                        val n = head.drop(1).toInt()
                        if (n == -1) return null
                        if (n !in 0..8388608) throw IOException("Invalid size")
                        val data = input.readNBytes(n)
                        if (data.size != n || line() != "") throw EOFException()
                        return data.toString(Charsets.US_ASCII)
                    }
                    else -> throw IOException("Redis error")
                }
            }
            if (send("AUTH", password) != "OK") throw IOException("Redis authentication failed")
            send(*args)
        }
}

class PgRedis(
    private val connect: () -> Connection,
    private val redis: LocalRedis,
    private val ttlMs: Long = 60000,
) : Tiers {
    init {
        require(ttlMs > 0)
    }

    private data class Row(val version: Version, val payload: String?, val pending: Boolean)

    fun initSchema() =
        connect().use { db ->
            db.createStatement().use {
                it.execute(
                    "CREATE TABLE IF NOT EXISTS dc_state(k text PRIMARY KEY,g bigint NOT NULL,r bigint NOT NULL,body text,pending boolean NOT NULL)"
                )
                it.execute(
                    "CREATE TABLE IF NOT EXISTS dc_seen(k text,kind text,token text,PRIMARY KEY(k,kind,token))"
                )
            }
        }

    private fun Connection.exec(sql: String, vararg params: Any?): Int =
        prepareStatement(sql).use { ps ->
            params.forEachIndexed { i, p -> ps.setObject(i + 1, p) }
            ps.executeUpdate()
        }

    private fun <T> locked(k: AccountKey, block: (Connection, Row) -> T): T =
        connect().use { db ->
            db.autoCommit = false
            try {
                val id = keyId(k)
                db.exec("INSERT INTO dc_state VALUES(?,0,0,NULL,false) ON CONFLICT DO NOTHING", id)
                val row =
                    db.prepareStatement(
                            "SELECT g,r,body,pending FROM dc_state WHERE k=? FOR UPDATE"
                        )
                        .use { ps ->
                            ps.setString(1, id)
                            ps.executeQuery().use { rs ->
                                check(rs.next())
                                Row(
                                    Version(rs.getLong(1), rs.getLong(2)),
                                    rs.getString(3),
                                    rs.getBoolean(4),
                                )
                            }
                        }
                val result = block(db, row)
                db.commit()
                result
            } catch (e: Throwable) {
                db.rollback()
                throw e
            }
        }

    private fun Connection.seen(k: AccountKey, kind: String, token: String) =
        prepareStatement("SELECT 1 FROM dc_seen WHERE k=? AND kind=? AND token=?").use { ps ->
            ps.setString(1, keyId(k))
            ps.setString(2, kind)
            ps.setString(3, token)
            ps.executeQuery().use { it.next() }
        }

    private fun redisKey(k: AccountKey, v: Version): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(keyId(k).toByteArray())
        return "dc:" +
            Base64.getUrlEncoder().encodeToString(digest) +
            ":" +
            v.generation +
            ":" +
            v.revision
    }

    override fun version(key: AccountKey) = locked(key) { _, row -> row.version }

    override fun durable(key: AccountKey) =
        locked(key) { _, row -> row.payload?.let { decode(key, row.version, it) } }

    override fun hot(key: AccountKey): Bill? {
        val v = version(key)
        val value =
            try {
                redis.command("GET", redisKey(key, v))
            } catch (_: IOException) {
                null
            }
        return value?.let { decode(key, v, it) }
    }

    override fun publishIfCurrent(bill: Bill, deviceCopy: Boolean, action: () -> Unit) =
        locked(bill.key) { _, row ->
            val allowed =
                if (deviceCopy) row.version == Version(0, 0) && bill.version.generation == 0L
                else row.version == bill.version && row.payload == encode(bill)
            if (allowed) action()
            allowed
        }

    override fun commit(bill: Bill, expected: Version, job: String?): Ack =
        write(bill, expected, job, true, true)

    fun write(bill: Bill, expected: Version, job: String?, promote: Boolean, flush: Boolean): Ack {
        val k = bill.key
        val ack =
            locked(k) { db, row ->
                if (job != null && db.seen(k, "job", job)) return@locked Ack.DUPLICATE
                if (row.version != expected || bill.version != expected.next())
                    return@locked Ack.SUPERSEDED
                row.payload?.let {
                    val old = decode(k, row.version, it)
                    if (bill.observedAt < old.observedAt || bill.verifiedAt < old.verifiedAt)
                        return@locked Ack.SUPERSEDED
                }
                if (job != null) db.exec("INSERT INTO dc_seen VALUES(?,?,?)", keyId(k), "job", job)
                db.exec(
                    "UPDATE dc_state SET r=?,body=?,pending=? WHERE k=?",
                    bill.version.revision,
                    encode(bill),
                    promote,
                    keyId(k),
                )
                Ack.APPLIED
            }
        if (ack == Ack.APPLIED && promote && flush) repair(k)
        return ack
    }

    fun invalidate(key: AccountKey, eventId: String) =
        locked(key) { db, row ->
            if (
                db.exec(
                    "INSERT INTO dc_seen VALUES(?,?,?) ON CONFLICT DO NOTHING",
                    keyId(key),
                    "payment",
                    eventId,
                ) == 0
            )
                return@locked Ack.DUPLICATE
            db.exec(
                "UPDATE dc_state SET g=?,r=0,body=NULL,pending=false WHERE k=?",
                row.version.invalidate().generation,
                keyId(key),
            )
            Ack.APPLIED
        }

    fun repairBatch(limit: Int): Int {
        require(limit in 1..1000)
        val keys =
            connect().use { db ->
                db.prepareStatement("SELECT k FROM dc_state WHERE pending ORDER BY k LIMIT ?")
                    .use { ps ->
                        ps.setInt(1, limit)
                        ps.executeQuery().use { rs ->
                            buildList {
                                while (rs.next()) DataInputStream(
                                        Base64.getDecoder().decode(rs.getString(1)).inputStream()
                                    )
                                    .use {
                                        add(
                                            AccountKey(
                                                it.readUTF(),
                                                it.readUTF(),
                                                it.readUTF(),
                                                it.readUTF(),
                                                it.readInt(),
                                            )
                                        )
                                    }
                            }
                        }
                    }
            }
        return keys.count { repair(it) }
    }

    fun pending(key: AccountKey) = locked(key) { _, row -> row.pending }

    fun repair(key: AccountKey): Boolean {
        val row = locked(key) { _, v -> v }
        if (!row.pending || row.payload == null) return false
        val ok =
            try {
                redis.command(
                    "SET",
                    redisKey(key, row.version),
                    row.payload,
                    "PX",
                    ttlMs.toString(),
                ) == "OK"
            } catch (_: IOException) {
                false
            }
        if (!ok) return false
        return locked(key) { db, current ->
            if (current.version != row.version || !current.pending) return@locked false
            db.exec("UPDATE dc_state SET pending=false WHERE k=?", keyId(key))
            true
        }
    }

    fun ttl(key: AccountKey) = redis.command("PTTL", redisKey(key, version(key)))!!.toLong()
}
