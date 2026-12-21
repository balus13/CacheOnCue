package io.github.balus13.cacheoncue.lettuce

import io.github.balus13.cacheoncue.storage.RedisSnapshots
import io.lettuce.core.ClientOptions
import io.lettuce.core.RedisClient
import io.lettuce.core.RedisURI
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.*

fun main(): Unit = runBlocking {
    val port = System.getenv("DC_REDIS").toInt()
    val secret = System.getenv("DC_RPASS")
    val uri =
        RedisURI.Builder.redis("127.0.0.1", port)
            .withPassword(secret.toCharArray())
            .withTimeout(Duration.ofSeconds(2))
            .build()
    val client = RedisClient.create(uri)
    client.options =
        ClientOptions.builder()
            .requestQueueSize(256)
            .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
            .build()
    try {
        val key = UUID.randomUUID()
        val payload = byteArrayOf(0, 13, 10, -1)
        val original = RedisSnapshots(port, secret)
        val hot = LettuceSnapshots(client, timeout = Duration.ofSeconds(1))
        hot.use {
            check(it.get(key) == null)
            original.put(key, payload)
            check(payload.contentEquals(it.get(key)))
            it.put(key, payload)
            check(payload.contentEquals(original.get(key)))
            println("CONNECTED")
            check(readln() == "go")
            coroutineScope {
                List(16) {
                        launch(Dispatchers.IO) {
                            val id = UUID.randomUUID()
                            repeat(32) {
                                hot.put(id, payload)
                                check(payload.contentEquals(hot.get(id)))
                            }
                        }
                    }
                    .joinAll()
            }
            println("SHARED")
            check(readln() == "down")
            check(runCatching { hot.get(key) }.isFailure)
            println("OFFLINE")
            check(readln() == "up")
            withTimeout(15000) {
                while (
                    runCatching {
                            hot.put(key, payload)
                            payload.contentEquals(hot.get(key))
                        }
                        .getOrDefault(false)
                        .not()
                ) {
                    delay(100)
                }
            }
        }
        check(runCatching { hot.get(key) }.isFailure)
        println("RECOVERED")
    } finally {
        client.shutdown()
    }
}
