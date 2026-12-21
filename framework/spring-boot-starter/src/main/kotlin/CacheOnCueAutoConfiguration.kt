package io.github.balus13.cacheoncue.spring

import io.github.balus13.cacheoncue.*
import io.github.balus13.cacheoncue.storage.*
import java.time.Duration
import java.util.UUID
import javax.sql.DataSource
import org.springframework.boot.actuate.health.Health
import org.springframework.boot.actuate.health.HealthIndicator
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.*
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean

/** Application boundary for a cache of UTF-8 snapshots with opaque string keys. */
fun interface SnapshotLoader {
    suspend fun load(key: String): String
}

@ConfigurationProperties("cacheoncue", ignoreUnknownFields = false)
class CacheOnCueProperties {
    var enabled = false
    var namespace = ""
    var installSchema = false
    var maxAge: Duration = Duration.ofHours(96)
    var refreshAfter: Duration = Duration.ofMinutes(15)
    var sourceTimeout: Duration = Duration.ofSeconds(10)
    var concurrency = 16
    var pending = 1024
    var revisionReuse: Duration = Duration.ZERO
    var redisHost = "127.0.0.1"
    var redisPort = 6379
    var redisPassword = ""
    var redisTtl: Duration = Duration.ofHours(24)
    var redisTimeout: Duration = Duration.ofSeconds(1)
    var managementEnabled = false
    var managementToken = ""

    fun policy(): StoragePolicy {
        require(namespace.isNotBlank() && namespace.length <= 128)
        require(refreshAfter <= maxAge)
        return StoragePolicy(
            maxAge,
            refreshAfter,
            sourceTimeout,
            concurrency,
            pending,
            revisionReuse,
        )
    }
}

private object Utf8Codec : SnapshotCodec<String> {
    override fun encode(value: String) = value.encodeToByteArray(throwOnInvalidSequence = true)

    override fun decode(bytes: ByteArray) = bytes.decodeToString(throwOnInvalidSequence = true)
}

@AutoConfiguration(after = [DataSourceAutoConfiguration::class])
@EnableConfigurationProperties(CacheOnCueProperties::class)
@ConditionalOnProperty(prefix = "cacheoncue", name = ["enabled"], havingValue = "true")
@ConditionalOnMissingBean(TieredCache::class)
class CacheOnCueAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(HotSnapshots::class)
    fun cacheOnCueRedis(config: CacheOnCueProperties): HotSnapshots {
        require(config.redisPassword.isNotBlank())
        return RedisSnapshots(
            config.redisHost,
            config.redisPort,
            config.redisPassword,
            config.redisTtl,
            Math.toIntExact(config.redisTimeout.toMillis()),
        )
    }

    @Bean(destroyMethod = "close")
    fun cacheOnCue(
        pool: DataSource,
        hot: HotSnapshots,
        loader: SnapshotLoader,
        config: CacheOnCueProperties,
    ): TieredCache<String> {
        val policy = config.policy()
        val db = PostgresSnapshots(pool, config.namespace)
        if (config.installSchema) db.install()
        return TieredCache(db, hot, Utf8Codec, CacheDataSource { loader.load(it) }, policy)
    }

    @Bean
    fun cacheOnCueHealthIndicator(pool: DataSource, hot: HotSnapshots): HealthIndicator =
        HealthIndicator {
            val durable =
                try {
                    pool.connection.use { db ->
                        db.createStatement().use {
                            it.queryTimeout = 3
                            it.executeQuery(
                                    "SELECT scope_id,cache_key,revision FROM cacheoncue_snapshots_v1 WHERE false"
                                )
                                .close()
                        }
                    }
                    true
                } catch (_: Exception) {
                    false
                }
            val fast =
                try {
                    hot.get(UUID(0, 0))
                    true
                } catch (_: Exception) {
                    false
                }
            (if (durable) Health.up() else Health.down())
                .withDetail("postgres", if (durable) "UP" else "DOWN")
                .withDetail("hot", if (fast) "UP" else "DEGRADED")
                .build()
        }

    @Bean
    @ConditionalOnProperty(
        prefix = "cacheoncue",
        name = ["management-enabled"],
        havingValue = "true",
    )
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    fun cacheOnCueManagement(cache: TieredCache<String>, config: CacheOnCueProperties) =
        CacheManagement(cache, config.managementToken)
}
