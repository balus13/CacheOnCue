package example.cacheoncue

import java.time.Clock
import java.time.Instant

// The trusted host owns the controller. Clients get only a Reader bound to a grant.
fun interface Reader<V : Any> {
    suspend fun read(key: AccountKey, display: (Snapshot<V>) -> Unit): Boolean
}

class SessionController<V : Any>(
    private val clock: Clock,
    private val lookup: suspend (AccountKey) -> Snapshot<V>?,
) {
    private val lock = Any()
    private var current: Any? = null

    fun revoke() = synchronized(lock) { current = null }

    fun grant(allowed: Set<AccountKey>, deadline: Instant): Reader<V> {
        val token = Any()
        val keys = allowed.toSet()
        synchronized(lock) { current = token }
        return Reader { key, display ->
            fun permitted() = current === token && key in keys && clock.instant() < deadline
            if (!synchronized(lock) { permitted() }) return@Reader false
            val snapshot = lookup(key) ?: return@Reader false
            synchronized(lock) {
                if (!permitted() || snapshot.key != key) return@synchronized false
                // Synchronous publication linearizes against a concurrent revoke.
                display(snapshot)
                true
            }
        }
    }
}
