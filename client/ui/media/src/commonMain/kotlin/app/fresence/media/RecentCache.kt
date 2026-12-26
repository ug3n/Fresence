package app.fresence.media

import coil3.Canvas
import coil3.Image
import coil3.memory.MemoryCache
import kotlin.jvm.Synchronized

class RecentCache<K, V : Any>(capacity: Int) {
    private val recency = MemoryCache.Builder().maxSizeBytes(capacity.toLong()).weakReferencesEnabled(false).build()
    private val values = HashMap<String, V>()

    @Synchronized
    operator fun get(key: K): V? {
        val id = key.toString()
        return if (recency[MemoryCache.Key(id)] == null) null else values[id]
    }

    @Synchronized
    operator fun set(key: K, value: V) {
        val id = key.toString()
        values[id] = value
        recency[MemoryCache.Key(id)] = MemoryCache.Value(Slot)
        values.keys.retainAll(recency.keys.mapTo(HashSet()) { it.key })
    }

    @Synchronized
    fun remove(key: K) {
        val id = key.toString()
        recency.remove(MemoryCache.Key(id))
        values -= id
    }

    @Synchronized
    fun clear() {
        recency.clear()
        values.clear()
    }

    private object Slot : Image {
        override val size = 1L
        override val width = 0
        override val height = 0
        override val shareable = true

        override fun draw(canvas: Canvas) = Unit
    }
}
