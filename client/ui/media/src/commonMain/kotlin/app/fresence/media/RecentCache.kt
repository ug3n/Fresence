package app.fresence.media

import androidx.collection.LruCache

class RecentCache<K : Any, V : Any>(capacity: Int, weigh: (V) -> Int = { 1 }) {
    private val values = object : LruCache<K, V>(capacity) {
        override fun sizeOf(key: K, value: V) = weigh(value)
    }

    operator fun get(key: K): V? = values[key]

    operator fun set(key: K, value: V) {
        values.put(key, value)
    }

    fun remove(key: K) {
        values.remove(key)
    }

    fun clear() = values.evictAll()
}
