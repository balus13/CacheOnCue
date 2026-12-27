package io.github.balus13.cacheoncue.spring

import io.github.balus13.cacheoncue.storage.*
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import org.springframework.context.annotation.AnnotationConfigApplicationContext

class StarterTest {
    @Test
    fun disabledByDefault() {
        AnnotationConfigApplicationContext(CacheOnCueAutoConfiguration::class.java).use {
            assertTrue(it.getBeansOfType(TieredCache::class.java).isEmpty())
            assertTrue(it.getBeansOfType(CacheManagement::class.java).isEmpty())
        }
    }

    @Test
    fun bindOverridesAndKeepManagementOff() {
        val config =
            Binder(
                    MapConfigurationPropertySource(
                        mapOf(
                            "cacheoncue.namespace" to "inventory",
                            "cacheoncue.max-age" to "8h",
                            "cacheoncue.refresh-after" to "10m",
                            "cacheoncue.concurrency" to "3",
                            "cacheoncue.revision-reuse" to "250ms",
                        )
                    )
                )
                .bind("cacheoncue", CacheOnCueProperties::class.java)
                .get()
        val policy = config.policy()
        assertEquals(Duration.ofHours(8), policy.maxAge)
        assertEquals(Duration.ofMinutes(10), policy.refreshAfter)
        assertEquals(3, policy.concurrency)
        assertEquals(Duration.ofMillis(250), policy.revisionReuse)
        assertFalse(config.managementEnabled)
        assertFalse(config.installSchema)
    }

    @Test
    fun rejectUnsafePolicy() {
        val config = CacheOnCueProperties()
        assertThrows(IllegalArgumentException::class.java) { config.policy() }
        config.namespace = "test"
        assertEquals(Duration.ZERO, config.policy().revisionReuse)
        config.revisionReuse = Duration.ofMinutes(6)
        assertThrows(IllegalArgumentException::class.java) { config.policy() }
        config.revisionReuse = Duration.ZERO
        config.maxAge = Duration.ofMinutes(1)
        assertThrows(IllegalArgumentException::class.java) { config.policy() }
        config.refreshAfter = Duration.ofSeconds(10)
        config.pending = 0
        assertThrows(IllegalArgumentException::class.java) { config.policy() }
    }

    @Test
    fun redisRequiresPasswordAndFiniteTimeout() {
        val cfg = CacheOnCueProperties()
        val auto = CacheOnCueAutoConfiguration()
        assertThrows(IllegalArgumentException::class.java) { auto.cacheOnCueRedis(cfg) }
        cfg.redisPassword = "fixture"
        cfg.redisTimeout = Duration.ofMinutes(2)
        assertThrows(IllegalArgumentException::class.java) { auto.cacheOnCueRedis(cfg) }
        cfg.redisTimeout = Duration.ofSeconds(1)
        cfg.redisHost = ""
        assertThrows(IllegalArgumentException::class.java) { auto.cacheOnCueRedis(cfg) }
    }
}
