package io.github.balus13.cacheoncue.adaptive

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Test

class DisplayAuthorizationTest {
    @Test
    fun revokeDuringVerification() = runBlocking {
        for (prepare in listOf(false, true)) {
            var allowed = true
            var writes = 0
            val store =
                object : DisplayStore<String> {
                    override suspend fun find(key: String): DisplayCopy<String>? = null

                    override suspend fun save(key: String, copy: DisplayCopy<String>) {
                        writes++
                    }

                    override suspend fun erase(key: String) = Unit
                }
            val reader =
                DisplayReads(
                    store,
                    {
                        allowed = false
                        Revisioned("private", 2)
                    },
                    { allowed },
                )
            val frames = mutableListOf<DisplayFrame<String>>()
            val failure =
                runCatching {
                        if (prepare) reader.prepare("tenant/account")
                        else reader.open("tenant/account").toList(frames)
                    }
                    .exceptionOrNull()
            check(failure is SecurityException && frames.isEmpty() && writes == 0)
            check(reader.meter.rates().fresh == 0L)
        }
    }
}
