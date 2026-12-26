package app.fresence.media

import androidx.collection.LruCache

class RecentCache<K : Any, V : Any>(capacity: Int) {
    private val values = LruCache<K, V>(capacity)

    operator fun get(key: K): V? = values[key]

    operator fun set(key: K, value: V) {
        values.put(key, value)
    }

    fun remove(key: K) {
        values.remove(key)
    }

    fun clear() = values.evictAll()
}
