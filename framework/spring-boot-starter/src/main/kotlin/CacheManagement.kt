package io.github.balus13.cacheoncue.spring

import io.github.balus13.cacheoncue.storage.*
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.*
import org.springframework.web.bind.annotation.*

/** Opt-in administrative operations. No cached contents or token values are returned. */
@ConditionalOnProperty(
    prefix = "cacheoncue",
    name = ["enabled", "management-enabled"],
    havingValue = "true",
)
@RestController
@RequestMapping("/cacheoncue/v1")
class CacheManagement(private val cache: TieredCache<String>, token: String) {
    private val expected = "Bearer $token".encodeToByteArray()

    init {
        require(token.length in 32..512 && token.all { it.code in 33..126 }) {
            "Configure a dedicated management token"
        }
    }

    private fun allowed(header: String?) =
        header != null && MessageDigest.isEqual(expected, header.encodeToByteArray())

    private fun denied() =
        ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
            .build<Void>()

    @GetMapping("/stats")
    fun stats(
        @RequestHeader(value = "Authorization", required = false) header: String?
    ): ResponseEntity<*> {
        if (!allowed(header)) return denied()
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(cache.metrics())
    }

    @PostMapping("/entries/{key}/refresh")
    suspend fun refresh(
        @RequestHeader(value = "Authorization", required = false) header: String?,
        @PathVariable("key") key: String,
    ) = execute(header, key) { cache.refresh(key) }

    @DeleteMapping("/entries/{key}")
    suspend fun invalidate(
        @RequestHeader(value = "Authorization", required = false) header: String?,
        @PathVariable("key") key: String,
    ) = execute(header, key) { cache.invalidateAsync(key) }

    private suspend fun execute(
        header: String?,
        key: String,
        operation: suspend () -> Unit,
    ): ResponseEntity<Void> {
        if (!allowed(header)) return denied()
        if (!key.matches(Regex("[A-Za-z0-9_-]{1,128}"))) return ResponseEntity.badRequest().build()
        return try {
            operation()
            ResponseEntity.noContent().build()
        } catch (_: TimeoutCancellationException) {
            ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).build()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: RevisionConflict) {
            ResponseEntity.status(HttpStatus.CONFLICT).build()
        } catch (_: Exception) {
            ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build()
        }
    }
}
