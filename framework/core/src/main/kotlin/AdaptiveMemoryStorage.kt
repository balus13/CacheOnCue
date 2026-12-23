package io.github.balus13.cacheoncue

/**
 * Two resident LRU queues split a fixed backing budget. Only keys and their former queue survive
 * eviction, for at most one additional capacity of history. One runtime owns the store.
 */
class AdaptiveMemoryStorage<K : Any, V : Any>(
    private val capacity: Int,
    private val hotCapacity: Int,
) : CacheStorage<K, V> {
    init {
        require(capacity > 0 && hotCapacity in 0..capacity)
    }

    private val recent = LinkedHashMap<K, Snapshot<V>>(16, 0.75f, true)
    private val reused = LinkedHashMap<K, Snapshot<V>>(16, 0.75f, true)
    private val hot = LinkedHashMap<K, Unit>(16, 0.75f, true)
    private val history = LinkedHashMap<K, Boolean>()
    private var target = capacity / 2

    override fun read(key: K): Snapshot<V>? {
        val snapshot = reused[key] ?: recent.remove(key)?.also { reused[key] = it } ?: return null
        hot[key]
        return snapshot
    }

    override fun write(key: K, snapshot: Snapshot<V>, tier: Tier) {
        writeAndEvict(key, snapshot, tier)
    }

    @JvmName("writeAndEvict")
    internal fun writeAndEvict(key: K, snapshot: Snapshot<V>, tier: Tier): K? {
        val wasReused = reused.remove(key) != null
        recent.remove(key)
        val remembered = history.remove(key)
        // A return from the recent queue calls for more room to establish reuse.
        if (remembered == true && target > 0) target--
        if (remembered == false && target < capacity) target++
        val victim = if (recent.size + reused.size == capacity) evict(remembered == true) else null
        if (wasReused || remembered != null) reused[key] = snapshot else recent[key] = snapshot

        if (tier == Tier.HOT && hotCapacity > 0) {
            hot[key] = Unit
            if (hot.size > hotCapacity) hot.remove(hot.keys.first())
        } else hot.remove(key)
        return victim
    }

    private fun evict(returningReuse: Boolean): K {
        val fromRecent =
            recent.isNotEmpty() &&
                (reused.isEmpty() ||
                    recent.size > target ||
                    (returningReuse && recent.size == target))
        val queue = if (fromRecent) recent else reused
        val victim = queue.keys.first()
        queue.remove(victim)
        hot.remove(victim)
        history[victim] = !fromRecent
        if (history.size > capacity) history.remove(history.keys.first())
        return victim
    }

    override fun remove(key: K) {
        recent.remove(key)
        reused.remove(key)
        hot.remove(key)
        history.remove(key)
    }

    fun tierOf(key: K): Tier? =
        when (key) {
            in hot -> Tier.HOT
            in recent,
            in reused -> Tier.BACKING
            else -> null
        }

    /** Current target for entries with no observed reuse. Inspect only on an idle store. */
    fun recentTarget(): Int = target

    fun historySize(): Int = history.size
}
