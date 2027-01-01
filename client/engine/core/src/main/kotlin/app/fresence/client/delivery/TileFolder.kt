package app.fresence.client.delivery

import app.fresence.model.RoomId
import app.fresence.model.tiles.LogHead
import app.fresence.model.tiles.TileReplay
import fresence.content.v1.Content
import fresence.content.v1.TileSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private val FOLD_EVERY = 1.minutes

internal class TileFolder(
    private val monotonic: () -> Duration,
    private val readHead: suspend (RoomId) -> LogHead?,
    private val own: (RoomId) -> List<HeldTile>,
    private val replay: (HeldTile) -> TileReplay,
    private val write: suspend (RoomId, Content) -> Unit,
    private val keep: suspend (RoomId, HeldTile) -> Boolean = { _, _ -> true },
    private val seal: suspend (RoomId, HeldTile, TileSnapshot) -> TileSnapshot? = { _, _, folded -> folded },
) {
    // The last fold of a room that wrote, or the one running now.
    private val claimed = MutableStateFlow(emptyMap<RoomId, Duration>())

    suspend fun fold(room: RoomId) {
        val now = monotonic()
        fun Map<RoomId, Duration>.taken() = this[room]?.let { now - it < FOLD_EVERY } == true
        if (claimed.getAndUpdate { if (it.taken()) it else it + (room to now) }.taken()) return
        var wrote = false
        try {
            val head = readHead(room) ?: return
            for (held in own(room)) {
                if (!keep(room, held)) continue
                val next = seal(room, held, held.folded(head, replay(held)) ?: continue) ?: continue
                write(room, Content(tile_snapshot = next))
                wrote = true
            }
        } finally {
            if (!wrote) claimed.update { it - room }
        }
    }
}
