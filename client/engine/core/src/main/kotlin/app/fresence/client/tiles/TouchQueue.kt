package app.fresence.client.tiles

import fresence.content.v1.TileTouches
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val TOUCH_GAP = 3.seconds

/** The touch lists this device has not written yet; `K` names one tile of one room. */
internal class TouchQueue<K : Any>(private val monotonic: () -> Duration, private val rooms: TileRooms, private val write: suspend (K, TileTouches) -> Unit) {
    private val unwritten = MutableStateFlow<Map<K, TileTouches>>(emptyMap())

    val changes: Flow<Unit> = unwritten.map { }

    operator fun get(key: K): TileTouches? = unwritten.value[key]

    /** False when the queue moved since `before` was read; the caller then reads again. */
    fun replace(key: K, before: TileTouches?, next: TileTouches): Boolean {
        val all = unwritten.value
        return all[key] === before && unwritten.compareAndSet(all, all + (key to next))
    }

    /** `next` gives null to leave the list as it is. */
    fun update(key: K, next: (TileTouches?) -> TileTouches?) = unwritten.update { all -> next(all[key])?.let { all + (key to it) } ?: all }

    suspend fun run() {
        val wrote = mutableMapOf<K, Duration>()
        while (true) {
            val waiting = unwritten.value
            if (waiting.isEmpty()) {
                unwritten.first { it.isNotEmpty() }
                continue
            }
            if (rooms.silent()) {
                rooms.changes.onStart { emit(Unit) }.first { !rooms.silent() }
                continue
            }
            val at = monotonic()
            val gaps = waiting.keys.associateWith { key -> wrote[key]?.let { it + TOUCH_GAP - at } ?: Duration.ZERO }
            val due = gaps.filterValues { it <= Duration.ZERO }.keys
            if (due.isEmpty()) {
                withTimeoutOrNull(gaps.values.min()) { unwritten.first { it.keys != waiting.keys } }
                continue
            }
            for (key in due) {
                wrote[key] = at
                writeOut(key, unwritten.value[key] ?: continue)
            }
        }
    }

    /** Writes what still waits for its turn. */
    suspend fun flush() {
        if (rooms.silent()) return
        for ((key, touches) in unwritten.value) writeOut(key, touches)
    }

    private suspend fun writeOut(key: K, touches: TileTouches) {
        write(key, touches)
        unwritten.update { if (it[key] === touches) it - key else it }
    }
}
