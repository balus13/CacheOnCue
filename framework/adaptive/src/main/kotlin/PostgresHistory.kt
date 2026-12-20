package io.github.balus13.cacheoncue.adaptive

import java.io.*
import java.sql.*
import java.time.*
import javax.sql.DataSource

/** Immutable monthly snapshots. The caller owns the JDBC pool, timeouts and schema. */
class PostgresHistory(private val pool: DataSource, private val namespace: String) : HistoryReader {
    init {
        require(namespace.isNotBlank() && namespace.length <= 128)
    }

    fun initialize() {
        pool.connection.use { db ->
            require(db.autoCommit)
            db.createStatement().use {
                it.execute(
                    """
                CREATE TABLE IF NOT EXISTS cacheoncue_history_v1 (
                    scope varchar(128) NOT NULL, source_id varchar(128) NOT NULL,
                    zone_id varchar(128) NOT NULL, cohort varchar(128) NOT NULL,
                    cycle date NOT NULL, payload bytea NOT NULL,
                    PRIMARY KEY(scope,source_id,zone_id,cohort,cycle)
                )"""
                        .trimIndent()
                )
            }
        }
    }

    private fun bind(q: PreparedStatement, segment: Segment<String>, month: YearMonth) {
        listOf(namespace, segment.partition, segment.zone.id, segment.group).forEachIndexed {
            i,
            value ->
            require(value.isNotBlank() && value.length <= 128)
            q.setString(i + 1, value)
        }
        q.setObject(5, month.atDay(1))
    }

    /** A retry of the identical batch is safe. A conflicting replacement fails. */
    fun save(
        segment: Segment<String>,
        month: YearMonth,
        records: Map<String, TimingSample>,
        cutoff: Instant,
    ) {
        require(records.isNotEmpty() && records.size <= 100000)
        val sorted = records.toSortedMap()
        TimingHistory(segment, sorted)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(sorted.size)
            for ((token, row) in sorted) {
                require(
                    token.length <= 128 &&
                        YearMonth.from(row.anchor) == month &&
                        row.finalizedAt <= cutoff
                )
                out.writeUTF(token)
                out.writeUTF(row.anchor.toString())
                out.writeUTF(row.issuedAt.toString())
                out.writeUTF(row.finalizedAt.toString())
                out.writeUTF(row.firstVisit?.toString().orEmpty())
                out.writeBoolean(row.changesKnown)
                out.writeUTF(row.lastChangeBeforeVisit?.toString().orEmpty())
            }
        }
        pool.connection.use { db ->
            require(db.autoCommit)
            db.prepareStatement(
                    """
                INSERT INTO cacheoncue_history_v1 VALUES (?,?,?,?,?,?)
                ON CONFLICT (scope,source_id,zone_id,cohort,cycle)
                DO UPDATE SET payload=excluded.payload WHERE cacheoncue_history_v1.payload=excluded.payload
            """
                        .trimIndent()
                )
                .use { q ->
                    bind(q, segment, month)
                    q.setBytes(6, bytes.toByteArray())
                    check(q.executeUpdate() == 1) { "Conflicting finalized history" }
                }
        }
    }

    override fun load(
        segment: Segment<String>,
        month: YearMonth,
        months: Int,
        cutoff: Instant,
    ): TimingHistory<String>? {
        require(months in 1..24)
        val records = mutableMapOf<String, TimingSample>()
        pool.connection.use { db ->
            db.prepareStatement(
                    """
                SELECT cycle,payload FROM cacheoncue_history_v1
                WHERE scope=? AND source_id=? AND zone_id=? AND cohort=? AND cycle>=? AND cycle<?
                ORDER BY cycle
            """
                        .trimIndent()
                )
                .use { q ->
                    bind(q, segment, month.minusMonths(months.toLong()))
                    q.setObject(6, month.atDay(1))
                    q.executeQuery().use { rs ->
                        while (rs.next()) {
                            val cycle = YearMonth.from(rs.getObject(1, LocalDate::class.java))
                            try {
                                DataInputStream(rs.getBinaryStream(2)).use { input ->
                                    val count = input.readInt()
                                    require(count in 1..100000)
                                    repeat(count) {
                                        val token = input.readUTF()
                                        val sample =
                                            TimingSample(
                                                LocalDateTime.parse(input.readUTF()),
                                                Instant.parse(input.readUTF()),
                                                Instant.parse(input.readUTF()),
                                                input
                                                    .readUTF()
                                                    .takeIf { it.isNotEmpty() }
                                                    ?.let(Instant::parse),
                                                input.readBoolean(),
                                                input
                                                    .readUTF()
                                                    .takeIf { it.isNotEmpty() }
                                                    ?.let(Instant::parse),
                                            )
                                        require(
                                            YearMonth.from(sample.anchor) == cycle &&
                                                token.isNotBlank()
                                        )
                                        if (sample.finalizedAt <= cutoff) {
                                            require(
                                                records.size < 100000 &&
                                                    records.put("$cycle/$token", sample) == null
                                            )
                                        }
                                    }
                                    require(input.read() == -1)
                                }
                            } catch (e: IOException) {
                                throw SQLException("Unreadable history", e)
                            } catch (e: DateTimeException) {
                                throw SQLException("Invalid cycle", e)
                            } catch (e: IllegalArgumentException) {
                                throw SQLException("Invalid or oversized history", e)
                            }
                        }
                    }
                }
        }
        return if (records.isEmpty()) null
        else
            try {
                TimingHistory(segment, records)
            } catch (e: IllegalArgumentException) {
                throw SQLException("Invalid history", e)
            }
    }

    fun pruneBefore(segment: Segment<String>, exclusive: YearMonth): Int =
        pool.connection.use { db ->
            require(db.autoCommit)
            db.prepareStatement(
                    "DELETE FROM cacheoncue_history_v1 WHERE scope=? AND source_id=? AND zone_id=? AND cohort=? AND cycle<?"
                )
                .use { q ->
                    bind(q, segment, exclusive)
                    q.executeUpdate()
                }
        }
}
