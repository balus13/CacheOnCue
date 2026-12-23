package io.github.balus13.cacheoncue

/** Fixed per-stripe budgets. An eviction never borrows space from another stripe. */
class StripedMemoryStorage<K : Any, V : Any>(capacity: Int, hotCapacity: Int, stripes: Int) :
    CacheStorage<K, V> {
    init {
        require(stripes in 1..capacity && stripes.countOneBits() == 1)
        require(hotCapacity == 0 || hotCapacity in stripes..capacity)
    }

    private class Hit<K : Any, V : Any>(val key: K, val snapshot: Snapshot<V>)

    private class Stripe<K : Any, V : Any>(val store: MemoryStorage<K, V>) {
        @Volatile private var recent: Hit<K, V>? = null
        private var previous: K? = null

        fun read(key: K): Snapshot<V>? {
            recent?.let { if (it.key === key) return it.snapshot }
            return synchronized(this) {
                if (recent != null) recent = null
                val hit = store.read(key)
                if (hit != null && previous === key) recent = Hit(key, hit)
                previous = if (hit == null) null else key
                hit
            }
        }

        fun revoke() {
            recent = null
            previous = null
        }
    }

    private val parts =
        List(stripes) { index ->
            fun share(total: Int) = total / stripes + if (index < total % stripes) 1 else 0
            Stripe(MemoryStorage<K, V>(share(capacity), share(hotCapacity)))
        }

    private fun part(key: K): Stripe<K, V> {
        val hash = key.hashCode()
        return parts[(hash xor (hash ushr 16)) and (parts.size - 1)]
    }

    override fun read(key: K) = part(key).read(key)

    override fun write(key: K, snapshot: Snapshot<V>, tier: Tier) {
        writeAndEvict(key, snapshot, tier)
    }

    @JvmName("writeAndEvict")
    internal fun writeAndEvict(key: K, snapshot: Snapshot<V>, tier: Tier): K? {
        val stripe = part(key)
        return synchronized(stripe) {
            stripe.revoke()
            stripe.store.writeAndEvict(key, snapshot, tier)
        }
    }

    override fun remove(key: K) {
        val stripe = part(key)
        synchronized(stripe) {
            stripe.revoke()
            stripe.store.remove(key)
        }
    }

    fun tierOf(key: K): Tier? {
        val stripe = part(key)
        return synchronized(stripe) { stripe.store.tierOf(key) }
    }
}
