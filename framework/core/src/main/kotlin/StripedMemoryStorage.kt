package io.github.balus13.cacheoncue

/** Fixed per-stripe budgets. An eviction never borrows space from another stripe. */
class StripedMemoryStorage<K : Any, V : Any>(capacity: Int, hotCapacity: Int, stripes: Int) :
    CacheStorage<K, V> {
    init {
        require(stripes in 1..capacity && stripes.countOneBits() == 1)
        require(hotCapacity == 0 || hotCapacity in stripes..capacity)
    }

    // Only the immutable fields are read outside the stripe monitor.
    private class Entry<K : Any, V : Any>(val key: K, val snapshot: Snapshot<V>) {
        var hot = false
        var older: Entry<K, V>? = null
        var newer: Entry<K, V>? = null
    }

    private class Stripe<K : Any, V : Any>(val capacity: Int, val hotCapacity: Int) {
        private val backing = LinkedHashMap<K, Entry<K, V>>(16, 0.75f, true)
        private var oldest: Entry<K, V>? = null
        private var newest: Entry<K, V>? = null
        private var hotSize = 0
        @Volatile private var recent: Entry<K, V>? = null
        private var previous: Entry<K, V>? = null

        private fun unlink(entry: Entry<K, V>) {
            if (!entry.hot) return
            if (oldest === entry) oldest = entry.newer
            if (newest === entry) newest = entry.older
            entry.older?.newer = entry.newer
            entry.newer?.older = entry.older
            entry.older = null
            entry.newer = null
            entry.hot = false
            hotSize--
        }

        private fun touch(entry: Entry<K, V>) {
            if (entry === newest) return
            unlink(entry)
            entry.older = newest
            newest?.newer = entry
            newest = entry
            if (oldest == null) oldest = entry
            entry.hot = true
            if (++hotSize > hotCapacity) unlink(checkNotNull(oldest))
        }

        fun read(key: K): Snapshot<V>? {
            recent?.let { if (it.key === key) return it.snapshot }
            return synchronized(this) {
                if (recent != null) recent = null
                val entry = backing[key]
                if (entry != null) {
                    if (entry.hot) touch(entry)
                    if (previous === entry) recent = entry
                }
                previous = entry
                entry?.snapshot
            }
        }

        @Synchronized
        fun write(key: K, snapshot: Snapshot<V>, tier: Tier): K? {
            recent = null
            previous = null
            val entry = Entry(key, snapshot)
            backing.put(key, entry)?.let { unlink(it) }
            var victim: K? = null
            if (backing.size > capacity) {
                val iterator = backing.entries.iterator()
                val eldest = iterator.next()
                victim = eldest.key
                unlink(eldest.value)
                iterator.remove()
            }
            if (tier == Tier.HOT && hotCapacity > 0) touch(entry)
            return victim
        }

        @Synchronized
        fun remove(key: K) {
            recent = null
            previous = null
            backing.remove(key)?.let { unlink(it) }
        }

        @Synchronized
        fun tierOf(key: K): Tier? {
            // A diagnostic lookup must leave both access orders unchanged.
            if (!backing.containsKey(key)) return null
            var cursor = newest
            while (cursor != null) {
                if (cursor.key == key) return Tier.HOT
                cursor = cursor.older
            }
            return Tier.BACKING
        }
    }

    private val parts =
        List(stripes) { index ->
            fun share(total: Int) = total / stripes + if (index < total % stripes) 1 else 0
            Stripe<K, V>(share(capacity), share(hotCapacity))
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
    internal fun writeAndEvict(key: K, snapshot: Snapshot<V>, tier: Tier) =
        part(key).write(key, snapshot, tier)

    override fun remove(key: K) = part(key).remove(key)

    fun tierOf(key: K) = part(key).tierOf(key)
}
