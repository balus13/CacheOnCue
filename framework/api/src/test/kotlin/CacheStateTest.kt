package io.github.balus13.cacheoncue

import java.time.*
import org.junit.Test

class CacheStateTest {
    @Test
    fun exactLimits() {
        val s = Snapshot("x", Instant.EPOCH)
        fun state(seconds: Long) =
            s.stateAt(Instant.ofEpochSecond(seconds), Duration.ofSeconds(5), Duration.ofSeconds(10))
        check(state(-1) == CacheState.Empty)
        check(state(4) == CacheState.Fresh(s))
        check(state(5) == CacheState.Stale(s))
        check(state(10) == CacheState.Stale(s))
        check(state(11) == CacheState.Empty)
    }
}
