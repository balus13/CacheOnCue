package io.github.balus13.cacheoncue.adaptive

import java.sql.Timestamp
import java.time.*
import javax.sql.DataSource
import kotlinx.coroutines.*

class PostgresDisplay<V : Any>(
    private val pool: DataSource,
    private val scope: String,
    private val encode: (V) -> ByteArray,
    private val decode: (ByteArray) -> V,
) : DisplayStore<V> {
    init {
        require(scope.isNotBlank())
    }

    fun initialize() {
        pool.connection.use { db ->
            require(db.autoCommit)
            db.createStatement().use {
                it.execute(
                    """CREATE TABLE IF NOT EXISTS coc_display_v1(
                scope text, token text, revision bigint NOT NULL, checked timestamptz NOT NULL,
                payload bytea NOT NULL, PRIMARY KEY(scope,token))"""
                )
            }
        }
    }

    private suspend fun <R> query(
        sql: String,
        key: String,
        run: (java.sql.PreparedStatement) -> R,
    ): R =
        withContext(Dispatchers.IO) {
            require(key.isNotBlank())
            pool.connection.use { db ->
                require(db.autoCommit)
                db.prepareStatement(sql).use { q ->
                    q.setString(1, scope)
                    q.setString(2, key)
                    run(q)
                }
            }
        }

    override suspend fun find(key: String) =
        query(
            "SELECT revision,checked,payload FROM coc_display_v1 WHERE scope=? AND token=?",
            key,
        ) { q ->
            q.executeQuery().use { r ->
                if (!r.next()) null
                else
                    DisplayCopy(
                        Revisioned(decode(r.getBytes(3)), r.getLong(1)),
                        r.getTimestamp(2).toInstant(),
                    )
            }
        }

    /**
     * Concurrent checks of one revision can finish in any order. Keep the newest check time and
     * reject only an older revision.
     */
    override suspend fun save(key: String, copy: DisplayCopy<V>) {
        query(
            """INSERT INTO coc_display_v1 AS d VALUES(?,?,?,?,?)
            ON CONFLICT(scope,token) DO UPDATE SET revision=excluded.revision,
            checked=CASE WHEN excluded.revision>d.revision THEN excluded.checked
            ELSE GREATEST(d.checked,excluded.checked) END,
            payload=CASE WHEN excluded.revision>d.revision OR excluded.checked>=d.checked
            THEN excluded.payload ELSE d.payload END
            WHERE excluded.revision>=d.revision""",
            key,
        ) { q ->
            q.setLong(3, copy.item.revision)
            q.setTimestamp(4, Timestamp.from(copy.verifiedAt))
            q.setBytes(5, encode(copy.item.value))
            check(q.executeUpdate() == 1) { "Superseded display write" }
        }
    }

    override suspend fun erase(key: String) {
        query("DELETE FROM coc_display_v1 WHERE scope=? AND token=?", key) { it.executeUpdate() }
    }

    fun purgeThrough(expiry: Instant): Int =
        pool.connection.use { db ->
            require(db.autoCommit)
            db.prepareStatement("DELETE FROM coc_display_v1 WHERE scope=? AND checked<=?").use {
                it.setString(1, scope)
                it.setTimestamp(2, Timestamp.from(expiry))
                it.executeUpdate()
            }
        }
}
