package io.github.balus13.cacheoncue

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Test

class EvictionSignalTest {
    @Test
    fun backingEvictionClearsObservers() = runBlocking {
        withTimeout(5000) {
            CacheOnCue.create<String, String> {
                    storage = MemoryStorage(2, 1)
                    source { it }
                }
                .use { cache ->
                    val events = Channel<Snapshot<String>?>(Channel.UNLIMITED)
                    val watch = launch { cache.observe("a").collect { events.send(it) } }
                    check(events.receive() == null)
                    cache.get("a")
                    check(events.receive()?.value == "a")
                    cache.get("b")
                    check(events.tryReceive().isFailure)
                    cache.get("c")
                    check(events.receive() == null)
                    watch.cancelAndJoin()
                }
        }
    }
}
