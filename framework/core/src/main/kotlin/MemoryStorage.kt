package io.github.balus13.cacheoncue

/** Bounded two-tier reference store. Both layers are volatile. */
class MemoryStorage<K : Any, V : Any>(
    private val capacity: Int = 1024,
    private val hotCapacity: Int = 128,
) : CacheStorage<K, V> {
    init {
        require(capacity > 0 && hotCapacity in 0..capacity)
    }

    private val backing = LinkedHashMap<K, Snapshot<V>>(16, 0.75f, true)
    private val hot = LinkedHashMap<K, Snapshot<V>>(16, 0.75f, true)

    override fun read(key: K): Snapshot<V>? {
        val snapshot = backing[key] ?: return null
        return hot[key] ?: snapshot
    }

    override fun write(key: K, snapshot: Snapshot<V>, tier: Tier) {
        writeAndEvict(key, snapshot, tier)
    }

    @JvmName("writeAndEvict")
    internal fun writeAndEvict(key: K, snapshot: Snapshot<V>, tier: Tier): K? {
        backing[key] = snapshot
        var evicted: K? = null
        if (backing.size > capacity) {
            evicted = backing.keys.first()
            remove(evicted)
        }
        if (tier == Tier.HOT && hotCapacity > 0) {
            hot[key] = snapshot
            if (hot.size > hotCapacity) {
                hot.remove(hot.keys.first())
            }
        } else {
            hot.remove(key)
        }
        return evicted
    }

    override fun remove(key: K) {
        backing.remove(key)
        hot.remove(key)
    }

    fun tierOf(key: K): Tier? =
        when (key) {
            in hot -> Tier.HOT
            in backing -> Tier.BACKING
            else -> null
        }
}
