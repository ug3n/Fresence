package app.fresence.client.delivery

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.tiles.HeldTouches
import app.fresence.model.tiles.LogHead
import app.fresence.model.tiles.TileReplay
import app.fresence.model.tiles.compareRank
import app.fresence.model.tiles.foldTouches
import app.fresence.model.tiles.shownState
import app.fresence.model.tiles.stamped
import app.fresence.model.tiles.touched
import app.fresence.model.tiles.uncoveredBy
import fresence.content.v1.Content
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import kotlin.time.Instant

internal class HeldTile(
    val owner: AccountId,
    val tile: String,
    val me: DeviceId,
    val view: TileView?,
    val logged: TileSnapshot?,
    val snapshot: TileSnapshot?,
    val mine: TileTouches,
    val touches: List<HeldTouches>,
) {
    suspend fun shown(replay: TileReplay): TileState? = snapshot?.let { shownState(it, touches, owner.bytes, replay) }

    fun touched(act: String, at: Instant, number: Double? = null, text: String? = null): TileTouches? =
        snapshot?.let { mine.uncoveredBy(logged, me.bytes).touched(it, me.bytes, act, at, number, text) }

    /** The list without touch `n` and those after it; null when a state already covers them all. */
    fun withdrawnFrom(n: Long): TileTouches? {
        val kept = mine.uncoveredBy(logged, me.bytes)
        val left = kept.touches.filter { it.n < n }
        return kept.copy(touches = left).takeIf { left.size < kept.touches.size }
    }

    suspend fun folded(head: LogHead, replay: TileReplay): TileSnapshot? {
        val state = snapshot?.takeIf { it.rev == view?.rev } ?: return null
        return foldTouches(state, touches, head, owner.bytes, replay)
    }
}

private fun current(logged: TileSnapshot?, queued: Content?): TileSnapshot? {
    if (queued == null) return logged
    val next = queued.tile_snapshot ?: return null
    return logged?.takeIf { compareRank(it, next) > 0 } ?: next
}

private fun Written.stampedTouches(): TileTouches? = content.tile_touches?.let { it.stamped(it, valueSeq) }

internal fun heldTile(
    written: List<Written>,
    queued: List<Content>,
    owner: AccountId,
    tile: String,
    account: AccountId,
    device: DeviceId,
    shows: (Written) -> Boolean = { true },
): HeldTile {
    fun queuedAt(key: String): Content? = queued.lastOrNull { objectKey(it) == key }
    fun loggedOfOwner(key: String): Content? = written.firstOrNull { it.author == owner && it.key == key && shows(it) }?.content

    val viewKey = tileViewKey(tile)
    val stateKey = tileStateKey(tile)
    val mineKey = touchesKey(owner, tile)
    val own = account == owner
    val view = (queuedAt(viewKey).takeIf { own } ?: loggedOfOwner(viewKey))?.tile_view
    val logged = loggedOfOwner(stateKey)?.tile_snapshot
    val snapshot = current(logged, queuedAt(stateKey).takeIf { own })

    val entries = written.filter { it.key == mineKey && it.content.tile_touches != null && shows(it) }
    val echo = entries.firstOrNull { it.author == account && it.device == device }
    val unsent = queuedAt(mineKey)?.tile_touches?.stamped(echo?.content?.tile_touches, echo?.valueSeq ?: 0)
    val mine = unsent ?: echo?.stampedTouches() ?: TileTouches(owner = owner.bytes, tile = tile)

    val held = entries.filter { unsent == null || it !== echo }.map { entry ->
        val list = checkNotNull(entry.content.tile_touches).touches
        HeldTouches(entry.author.bytes, entry.device.bytes, list, entry.valueSeq, entry.receivedAt)
    }
    val queuedList = unsent?.let { HeldTouches(account.bytes, device.bytes, it.touches) }
    return HeldTile(owner, tile, device, view, logged, snapshot, mine, held + listOfNotNull(queuedList))
}
