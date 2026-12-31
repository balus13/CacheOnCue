package io.github.balus13.cacheoncue.adaptive

import java.sql.*
import java.time.*
import java.time.temporal.ChronoUnit
import javax.sql.DataSource

/** Blocking JDBC. One immutable completion per source and cycle. Charged on claim. */
class InvoiceQueue(
    private val pool: DataSource,
    private val scope: String,
    private val event: InvoiceReady,
    private val cycleLimit: Int,
    private val hourLimit: Int,
    private val clock: Clock = Clock.systemUTC(),
) {
    init {
        require(scope.isNotBlank() && cycleLimit >= 0 && hourLimit >= 0)
    }

    private val identity =
        listOf(scope, event.calendar.source, event.month.toString()).joinToString("") {
            "${it.length}:$it"
        }
    private val manifest =
        listOf(
                event.calendar.zone.id,
                event.calendar.day,
                event.calendar.time,
                event.readyAt,
                event.end,
                cycleLimit,
                hourLimit,
            )
            .joinToString("|")

    private fun <T> locked(block: (Connection) -> T): T =
        pool.connection.use { db ->
            require(db.autoCommit)
            db.autoCommit = false
            var settled = false
            try {
                db.prepareStatement("SELECT manifest FROM coc_invoice_v1 WHERE id=? FOR UPDATE")
                    .use { q ->
                        q.setString(1, identity)
                        q.executeQuery().use {
                            check(it.next() && it.getString(1) == manifest) {
                                "Missing or conflicting invoice event"
                            }
                        }
                    }
                val result = block(db)
                db.commit()
                settled = true
                result
            } catch (e: Throwable) {
                try {
                    db.rollback()
                    settled = true
                } catch (rollback: SQLException) {
                    e.addSuppressed(rollback)
                }
                throw e
            } finally {
                // Pools need not reset a returned connection. After a failed rollback keep
                // auto-commit off, so the next borrower rejects the connection.
                if (settled) {
                    try {
                        db.autoCommit = true
                    } catch (_: SQLException) {
                        // The outcome is already known.
                    }
                }
            }
        }

    fun initialize() {
        pool.connection.use { db ->
            require(db.autoCommit)
            db.createStatement().use { s ->
                s.execute(
                    "CREATE TABLE IF NOT EXISTS coc_invoice_v1(id text PRIMARY KEY,manifest text NOT NULL,used int NOT NULL DEFAULT 0)"
                )
                s.execute(
                    """CREATE TABLE IF NOT EXISTS coc_prepare_v1(
                id text REFERENCES coc_invoice_v1, token text, due timestamptz NOT NULL, score double precision NOT NULL,
                claimed timestamptz, PRIMARY KEY(id,token))"""
                )
                s.execute(
                    "CREATE INDEX IF NOT EXISTS coc_due_v1 ON coc_prepare_v1(id,score DESC,due,token) WHERE claimed IS NULL"
                )
                s.execute("CREATE INDEX IF NOT EXISTS coc_claim_v1 ON coc_prepare_v1(id,claimed)")
            }
            db.prepareStatement(
                    "INSERT INTO coc_invoice_v1(id,manifest) VALUES(?,?) ON CONFLICT DO NOTHING"
                )
                .use {
                    it.setString(1, identity)
                    it.setString(2, manifest)
                    it.executeUpdate()
                }
        }
        locked { Unit }
    }

    fun offer(key: String, predicted: LocalDate, leadDays: Int, probability: Double): Boolean {
        require(key.isNotBlank() && probability in 0.0..1.0)
        val due = event.window(predicted, leadDays)
        if (due >= event.end || clock.instant() >= event.end) return false
        return pool.connection.use { db ->
            require(db.autoCommit)
            db.prepareStatement(
                    """INSERT INTO coc_prepare_v1(id,token,due,score)
            SELECT id,?,?,? FROM coc_invoice_v1 WHERE id=? AND manifest=? ON CONFLICT DO NOTHING"""
                )
                .use {
                    it.setString(1, key)
                    it.setTimestamp(2, Timestamp.from(due))
                    it.setDouble(3, probability)
                    it.setString(4, identity)
                    it.setString(5, manifest)
                    it.executeUpdate() == 1
                }
        }
    }

    fun claim(maxBatch: Int): List<String> {
        require(maxBatch in 1..1000)
        return locked { db ->
            val now = clock.instant()
            if (now < event.readyAt || now >= event.end) return@locked emptyList()
            val hour = now.truncatedTo(ChronoUnit.HOURS)
            val remaining =
                db.prepareStatement(
                        """SELECT used,(SELECT count(*) FROM coc_prepare_v1
                WHERE id=? AND claimed>=?) FROM coc_invoice_v1 WHERE id=?"""
                    )
                    .use { q ->
                        q.setString(1, identity)
                        q.setTimestamp(2, Timestamp.from(hour))
                        q.setString(3, identity)
                        q.executeQuery().use { r ->
                            check(r.next())
                            minOf(maxBatch, cycleLimit - r.getInt(1), hourLimit - r.getInt(2))
                        }
                    }
            if (remaining <= 0) return@locked emptyList()
            val keys =
                db.prepareStatement(
                        """WITH selected AS (
                SELECT token FROM coc_prepare_v1 WHERE id=? AND claimed IS NULL AND due<=?
                ORDER BY score DESC,due,token LIMIT ?)
                UPDATE coc_prepare_v1 SET claimed=? WHERE id=? AND token IN (SELECT token FROM selected)
                RETURNING token"""
                    )
                    .use { q ->
                        q.setString(1, identity)
                        q.setTimestamp(2, Timestamp.from(now))
                        q.setInt(3, remaining)
                        q.setTimestamp(4, Timestamp.from(now))
                        q.setString(5, identity)
                        q.executeQuery().use { r ->
                            buildList { while (r.next()) add(r.getString(1)) }
                        }
                    }
            db.prepareStatement("UPDATE coc_invoice_v1 SET used=used+? WHERE id=?").use {
                it.setInt(1, keys.size)
                it.setString(2, identity)
                it.executeUpdate()
            }
            keys
        }
    }
}
