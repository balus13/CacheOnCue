package io.github.balus13.cacheoncue.adaptive

import io.github.balus13.cacheoncue.CacheOnCue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import org.junit.Test

class RestartTest {
    @Test
    fun lostPushAfterReopening() = runBlocking {
        // The durable display survives recreation of all process-local readers.
        val archive =
            object : DisplayStore<String> {
                var saved: DisplayCopy<String>? = null

                override suspend fun find(key: String) = saved

                override suspend fun save(key: String, copy: DisplayCopy<String>) {
                    saved = copy
                }

                override suspend fun erase(key: String) {
                    saved = null
                }
            }
        fun reader(load: suspend (String) -> Revisioned<String>) =
            DisplayReads(archive, load, { true })
        reader { Revisioned("before", 1) }.prepare("a")
        val down = reader { throw RevisionUnavailable() }.open("a").toList()
        check(down.map { it.state } == listOf(DisplayState.CHECKING, DisplayState.UNAVAILABLE))
        check(archive.saved!!.item.revision == 1L)
        val frames = reader { Revisioned("after", 9) }.open("a").toList()
        check(frames.map { it.value } == listOf("before", "after"))
        check(frames.last().state == DisplayState.CONFIRMED)
        check(archive.saved!!.item.revision == 9L)
    }

    @Test
    fun concurrentMissedRevisionsAndDuplicateInvalidations() = runBlocking {
        val revision = AtomicInteger(1)
        withTimeout(30000) {
            repeat(3) {
                CacheOnCue.create<String, Revisioned<Int>> {
                        source {
                            val v = revision.get()
                            Revisioned(v, v.toLong())
                        }
                    }
                    .use { cache ->
                        val strict = ConfirmedReads(cache) { revision.get().toLong() }
                        repeat(12) { wave ->
                            val expected = revision.addAndGet(3)
                            if (wave % 2 == 0) repeat(2) { strict.onPush("a") }
                            val results =
                                List(32) { async(Dispatchers.Default) { strict.get("a") } }
                                    .awaitAll()
                            check(results.all { it == expected })
                        }
                    }
            }
        }
    }
}
