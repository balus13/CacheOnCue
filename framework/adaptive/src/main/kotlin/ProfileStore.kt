package io.github.balus13.cacheoncue.adaptive

import java.time.*
import javax.sql.DataSource

enum class DecisionCause {
    SELECTED,
    RETAINED,
    QUALITY,
    INSUFFICIENT,
    INCOMPLETE,
    REPEAT_STALE,
}

data class ProfileState(
    val source: String,
    val zone: ZoneId,
    val cycle: YearMonth,
    val profile: PrefetchProfile,
    val cause: DecisionCause,
) {
    init {
        require(source.isNotBlank() && source.length <= 128)
    }

    fun active(now: Instant, guard: SourceGuard): PrefetchProfile {
        val next = cycle.plusMonths(1)
        val end = next.atDay(1).atStartOfDay(zone).toInstant()
        return if (
            YearMonth.from(now.atZone(zone)) == next && Duration.between(end, now) <= guard.maxAge
        )
            profile
        else PrefetchProfile.DEMAND
    }
}

/** Atomically accept only newer cycles. A second writer must reload the winning decision. */
interface ProfileStore {
    fun latest(source: String, zone: ZoneId): ProfileState?

    fun advance(state: ProfileState): Boolean
}

class PostgresProfiles(private val pool: DataSource, private val namespace: String) : ProfileStore {
    init {
        require(namespace.isNotBlank() && namespace.length <= 128)
    }

    fun initialize() {
        pool.connection.use { db ->
            require(db.autoCommit)
            db.createStatement().use {
                it.execute(
                    """
            CREATE TABLE IF NOT EXISTS cacheoncue_profiles_v1 (
                scope varchar(128) NOT NULL, source_id varchar(128) NOT NULL,
                zone_id varchar(128) NOT NULL, cycle date NOT NULL,
                profile varchar(32) NOT NULL, cause varchar(32) NOT NULL,
                PRIMARY KEY(scope,source_id,zone_id)
            )
            """
                        .trimIndent()
                )
            }
        }
    }

    override fun latest(source: String, zone: ZoneId): ProfileState? =
        pool.connection.use { db ->
            db.prepareStatement(
                    "SELECT cycle,profile,cause FROM cacheoncue_profiles_v1 WHERE scope=? AND source_id=? AND zone_id=?"
                )
                .use { q ->
                    q.setString(1, namespace)
                    q.setString(2, source)
                    q.setString(3, zone.id)
                    q.executeQuery().use { rs ->
                        if (!rs.next()) null
                        else
                            ProfileState(
                                source,
                                zone,
                                YearMonth.from(rs.getObject(1, LocalDate::class.java)),
                                PrefetchProfile.valueOf(rs.getString(2)),
                                DecisionCause.valueOf(rs.getString(3)),
                            )
                    }
                }
        }

    override fun advance(state: ProfileState): Boolean =
        pool.connection.use { db ->
            require(db.autoCommit)
            db.prepareStatement(
                    """
            INSERT INTO cacheoncue_profiles_v1(scope,source_id,zone_id,cycle,profile,cause)
            VALUES (?,?,?,?,?,?)
            ON CONFLICT (scope,source_id,zone_id) DO UPDATE
            SET cycle=excluded.cycle,profile=excluded.profile,cause=excluded.cause
            WHERE cacheoncue_profiles_v1.cycle<excluded.cycle
        """
                        .trimIndent()
                )
                .use { q ->
                    q.setString(1, namespace)
                    q.setString(2, state.source)
                    q.setString(3, state.zone.id)
                    q.setObject(4, state.cycle.atDay(1))
                    q.setString(5, state.profile.name)
                    q.setString(6, state.cause.name)
                    q.executeUpdate() == 1
                }
        }
}
