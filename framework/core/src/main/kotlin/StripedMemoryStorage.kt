package io.github.balus13.cacheoncue

/** Fixed per-stripe budgets. An eviction never borrows space from another stripe. */
class StripedMemoryStorage<K : Any, V : Any>(capacity: Int, hotCapacity: Int, stripes: Int) :
    CacheStorage<K, V> {
    companion object {
        /**
         * A starting point for balanced traffic. Never divides a nonempty tier into empty stripes.
         */
        @JvmStatic
        fun stripeCount(capacity: Int, hotCapacity: Int, readers: Int): Int {
            require(capacity > 0 && hotCapacity in 0..capacity && readers > 0)
            val limit = if (hotCapacity == 0) capacity else hotCapacity
            val target = minOf(128, readers.coerceAtMost(32) * 4)
            return minOf(limit, target, maxOf(1, capacity / 16)).takeHighestOneBit()
        }

        @JvmStatic
        fun <K : Any, V : Any> forReaders(
            capacity: Int,
            hotCapacity: Int,
            readers: Int,
        ): StripedMemoryStorage<K, V> =
            StripedMemoryStorage(capacity, hotCapacity, stripeCount(capacity, hotCapacity, readers))
    }

    init {
        require(stripes in 1..capacity && stripes.countOneBits() == 1)
        require(hotCapacity == 0 || hotCapacity in stripes..capacity)
    }

    // A resident key never changes. Readers can observe only whole immutable snapshots.
    // A removed entry is never reused for a different key or generation.
    private class Entry<K : Any, V : Any>(val key: K, @Volatile var snapshot: Snapshot<V>) {
        var prior: Entry<K, V>? = null
        var next: Entry<K, V>? = null
        var hot = false
        var older: Entry<K, V>? = null
        var newer: Entry<K, V>? = null
    }

    private class Stripe<K : Any, V : Any>(val capacity: Int, val hotCapacity: Int) {
        private var backing: HashMap<K, Entry<K, V>>? = null
        private var first: Entry<K, V>? = null
        private var last: Entry<K, V>? = null
        private var oldest: Entry<K, V>? = null
        private var newest: Entry<K, V>? = null
        private var hotSize = 0
        @Volatile private var recent: Entry<K, V>? = null
        private var previous: Entry<K, V>? = null

        private fun detach(entry: Entry<K, V>) {
            if (first === entry) first = entry.next
            if (last === entry) last = entry.prior
            entry.prior?.next = entry.next
            entry.next?.prior = entry.prior
            entry.prior = null
            entry.next = null
        }

        private fun append(entry: Entry<K, V>) {
            entry.prior = last
            last?.next = entry
            last = entry
            if (first == null) first = entry
        }

        private fun discard(entry: Entry<K, V>) {
            detach(entry)
            unlink(entry)
        }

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
                val entry = backing?.get(key)
                if (entry != null) {
                    if (entry !== last) {
                        detach(entry)
                        append(entry)
                        if (entry.hot) touch(entry)
                    }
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
            val index = backing ?: HashMap<K, Entry<K, V>>().also { backing = it }
            val resident = index[key]
            val entry =
                if (resident == null) {
                    Entry(key, snapshot).also { index[key] = it }
                } else {
                    discard(resident)
                    resident.snapshot = snapshot
                    resident
                }
            append(entry)
            var victim: K? = null
            if (index.size > capacity) {
                val eldest = checkNotNull(first)
                victim = eldest.key
                index.remove(eldest.key)
                discard(eldest)
            }
            if (tier == Tier.HOT && hotCapacity > 0) touch(entry)
            return victim
        }

        @Synchronized
        fun remove(key: K) {
            recent = null
            previous = null
            val index = backing ?: return
            index.remove(key)?.let { discard(it) }
            if (index.isEmpty()) backing = null
        }

        @Synchronized
        fun tierOf(key: K): Tier? {
            val entry = backing?.get(key) ?: return null
            return if (entry.hot) Tier.HOT else Tier.BACKING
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
