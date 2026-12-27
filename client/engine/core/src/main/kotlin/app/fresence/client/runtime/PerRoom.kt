package app.fresence.client.runtime

import app.fresence.model.RoomId
import kotlinx.coroutines.flow.MutableStateFlow

internal class PerRoom<F : Any, T : Any> {
    private class Built<F, T>(val from: F, val value: T?)

    private val last = MutableStateFlow(emptyMap<RoomId, Built<F, T>>())

    fun <E> build(rooms: Map<RoomId, E>, from: (RoomId, E) -> F?, value: (F) -> T?): Map<RoomId, T> {
        val held = last.value
        val next = buildMap {
            for ((room, entry) in rooms) {
                val inputs = from(room, entry) ?: continue
                val old = held[room]
                put(room, old?.takeIf { it.from == inputs } ?: Built(inputs, value(inputs).let { if (it == old?.value) old?.value else it }))
            }
        }
        last.value = next
        return buildMap { for ((room, built) in next) built.value?.let { put(room, it) } }
    }
}
