package app.fresence.client.collect

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet

data class PlayerCandidate(val key: String, val playing: Boolean, val wantedRank: Int?)

class PlayerPick {
    private data class Memory(val wasPlaying: Set<String> = emptySet(), val last: String? = null)

    private val memory = MutableStateFlow(Memory())

    fun pick(candidates: List<PlayerCandidate>): String? = memory.updateAndGet { next(it, candidates) }.last

    private fun next(memory: Memory, candidates: List<PlayerCandidate>): Memory {
        val playing = candidates.filter { it.playing }
        val order = compareBy<PlayerCandidate> { it.wantedRank ?: Int.MAX_VALUE }
            .thenBy { it.key in memory.wasPlaying }
            .thenBy { it.key != memory.last }
            .thenBy { it.key }
        val picked = playing.minWithOrNull(order)?.key ?: memory.last?.takeIf { key -> candidates.any { it.key == key } }
        return Memory(playing.mapTo(mutableSetOf()) { it.key }, picked)
    }
}
