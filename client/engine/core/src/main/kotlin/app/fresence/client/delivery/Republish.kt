package app.fresence.client.delivery

import app.fresence.model.RoomId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

// Rooms that must be written again though their content is unchanged. A request bumps the room's generation; a consumer
// takes a snapshot when it starts and settles that snapshot after the write, which drops a room only if nobody asked
// again since. A request that lands during a write therefore survives it, and a write that fails simply does not settle.
internal class Republish {
    private class State(val seq: Long = 0, val gens: Map<RoomId, Long> = emptyMap())

    private val state = MutableStateFlow(State())

    fun request(room: RoomId) {
        state.update { State(it.seq + 1, it.gens + (room to it.seq + 1)) }
    }

    fun pending(): Set<RoomId> = state.value.gens.keys

    fun snapshot(): Map<RoomId, Long> = state.value.gens

    fun settle(snapshot: Map<RoomId, Long>) {
        state.update { cur -> State(cur.seq, cur.gens.filter { (room, gen) -> snapshot[room] != gen }) }
    }
}
