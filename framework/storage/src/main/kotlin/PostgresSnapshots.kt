package io.github.balus13.cacheoncue.storage

import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

internal const val MAX_BYTES = 4 * 1024 * 1024

internal fun digest(bytes: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(bytes)

internal fun validateId(id: String) {
    require(id.length in 1..256 && id.all { it.code in 33..126 }) {
        "Use an opaque ASCII identifier"
    }
}

internal data class Head(val revision: UUID, val time: Instant?, val checksum: ByteArray?)

internal interface Ledger {
    fun head(key: String): Head?

    fun revisions(keys: List<String>): Map<String, UUID?> =
        keys.associateWith { head(it)?.revision }

    fun payload(key: String, revision: UUID): ByteArray?

    fun commit(key: String, expected: UUID?, time: Instant, bytes: ByteArray): UUID?

    fun invalidate(key: String)
}

/** Blocking JDBC adapter. Supply a DataSource with bounded pool and network timeouts. */
class PostgresSnapshots(private val pool: DataSource, private val namespace: String) {
    init {
        validateId(namespace)
    }

    fun install() {
        pool.connection.use { db ->
            check(db.autoCommit)
            db.createStatement().use {
                it.queryTimeout = 5
                it.execute(
                    """CREATE TABLE IF NOT EXISTS cacheoncue_snapshots_v1 (
                       scope_id text NOT NULL, cache_key text NOT NULL, revision uuid NOT NULL,
                       epoch_sec bigint, nano integer, checksum bytea, payload bytea,
                       PRIMARY KEY(scope_id,cache_key),
                       CHECK ((payload IS NULL AND epoch_sec IS NULL AND nano IS NULL AND checksum IS NULL)
                         OR (payload IS NOT NULL AND epoch_sec IS NOT NULL AND nano IS NOT NULL
                         AND nano BETWEEN 0 AND 999999999 AND checksum IS NOT NULL
                         AND octet_length(checksum)=32 AND octet_length(payload) <= $MAX_BYTES))
                    )"""
                )
            }
        }
    }

    private fun <T> sql(key: String, query: String, action: java.sql.PreparedStatement.() -> T): T {
        validateId(key)
        return pool.connection.use { db ->
            check(db.autoCommit)
            db.prepareStatement(query).use {
                it.queryTimeout = 5
                it.setString(1, namespace)
                it.setString(2, key)
                it.action()
            }
        }
    }

    internal val ledger =
        object : Ledger {
            override fun head(key: String): Head? =
                sql(
                    key,
                    "SELECT revision,epoch_sec,nano,checksum FROM cacheoncue_snapshots_v1 WHERE scope_id=? AND cache_key=?",
                ) {
                    executeQuery().use { rows ->
                        if (!rows.next()) return@use null
                        val second = rows.getLong(2)
                        val time =
                            if (rows.wasNull()) null
                            else Instant.ofEpochSecond(second, rows.getLong(3))
                        Head(rows.getObject(1, UUID::class.java), time, rows.getBytes(4))
                    }
                }

            override fun revisions(keys: List<String>): Map<String, UUID?> {
                require(keys.size in 1..512)
                return pool.connection.use { db ->
                    val ids = db.createArrayOf("text", keys.toTypedArray())
                    try {
                        db.prepareStatement(
                                "SELECT cache_key, revision FROM cacheoncue_snapshots_v1 WHERE scope_id=? AND cache_key=ANY(?)"
                            )
                            .use { stmt ->
                                stmt.queryTimeout = 5
                                stmt.setString(1, namespace)
                                stmt.setArray(2, ids)
                                stmt.executeQuery().use { rows ->
                                    buildMap {
                                        while (rows.next()) put(
                                            rows.getString(1),
                                            rows.getObject(2, UUID::class.java),
                                        )
                                    }
                                }
                            }
                    } finally {
                        ids.free()
                    }
                }
            }

            override fun payload(key: String, revision: UUID): ByteArray? =
                sql(
                    key,
                    "SELECT payload FROM cacheoncue_snapshots_v1 WHERE scope_id=? AND cache_key=? AND revision=?",
                ) {
                    setObject(3, revision)
                    executeQuery().use { if (it.next()) it.getBytes(1) else null }
                }

            override fun commit(
                key: String,
                expected: UUID?,
                time: Instant,
                bytes: ByteArray,
            ): UUID? {
                require(bytes.size <= MAX_BYTES)
                val revision = UUID.randomUUID()
                val query =
                    if (expected == null)
                        """INSERT INTO cacheoncue_snapshots_v1(scope_id,cache_key,revision,epoch_sec,nano,checksum,payload)
                   VALUES (?,?,?,?,?,?,?) ON CONFLICT(scope_id,cache_key) DO NOTHING"""
                    else
                        """WITH target AS (SELECT ?::text s, ?::text k)
                   UPDATE cacheoncue_snapshots_v1 AS t SET revision=?,epoch_sec=?,nano=?,checksum=?,payload=?
                   FROM target WHERE t.scope_id=target.s AND t.cache_key=target.k AND t.revision=?"""
                return sql(key, query) {
                    setObject(3, revision)
                    setLong(4, time.epochSecond)
                    setInt(5, time.nano)
                    setBytes(6, digest(bytes))
                    setBytes(7, bytes)
                    if (expected != null) setObject(8, expected)
                    if (executeUpdate() == 1) revision else null
                }
            }

            override fun invalidate(key: String) {
                sql(
                    key,
                    """INSERT INTO cacheoncue_snapshots_v1(scope_id,cache_key,revision) VALUES(?,?,?)
                ON CONFLICT(scope_id,cache_key) DO UPDATE SET revision=EXCLUDED.revision,
                epoch_sec=NULL,nano=NULL,checksum=NULL,payload=NULL""",
                ) {
                    setObject(3, UUID.randomUUID())
                    check(executeUpdate() == 1)
                }
            }
        }
}
