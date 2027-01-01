package app.fresence.client.tiles.drawings

import app.fresence.client.store.unpackedArt
import app.fresence.model.HeldDrawing
import app.fresence.model.shownDrawing
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileWithdrawal
import okio.ByteString
import kotlin.time.Instant

/** What took a tile away from a room: the place of that write in the account group's log and, of a timed incognito, its end. */
internal data class TileHide(val place: Long, val until: Instant? = null)

/** One tile in one room as `device` sees it; `held` is of all devices the account has or had. */
internal class TileInRoom(private val device: ByteString, private val held: List<HeldDrawing>, private val now: Instant) {
    /** Null when `next` would not be on show, or a sibling already shows the same or as much as this device knows. */
    fun drawingDue(next: TileDrawing): TileDrawing? {
        val shown = shownDrawing(held, now)
        val after = shownDrawing(held.filter { it.device != device } + HeldDrawing(device, next, withdrawal = mine?.withdrawal), now)
        return when {
            after?.device != device || after.drawing !== next -> null
            shown == null -> next
            next.seq > shown.drawing.seq || shown.device == device -> next.takeIf { !it.looksLike(shown.drawing) }
            else -> next.takeIf { shown.drawing.isOver() }
        }
    }

    /**
     * `place` is where this device has read the account group's log to. Null before it has read the hide itself: the queued
     * hide may still lose, and a drawing made after it lands has to be covered too.
     */
    fun withdrawalDue(tile: String, hide: TileHide, place: Long): TileWithdrawal? {
        if (place < hide.place || held.any { it.withdrawal?.holds(hide) == true }) return null
        if (hide.until == null) return TileWithdrawal(tile = tile, seq = place)
        return TileWithdrawal(tile = tile, seq = place, until = hide.until.toWire(), standing_seq = mine?.withdrawal?.standing() ?: 0)
    }

    private val mine get() = held.firstOrNull { it.device == device }

    private fun TileDrawing.isOver() = valid_until?.let { it.toInstant() <= now } ?: true

    private fun TileDrawing.looksLike(other: TileDrawing) = (isOver() || !other.isOver()) && format == other.format &&
        fromNow().let { it != null && it == other.fromNow() }

    // Without their times: a start or an end that moved alone is not worth a new drawing.
    private fun TileDrawing.fromNow(): List<TileArt>? {
        val whole = unpackedArt(art) ?: return null
        val current = starts.indexOfLast { it.toInstant() <= now }.coerceAtLeast(0)
        return (current until maxOf(starts.size, 1)).map(whole::shownAt)
            .fold(emptyList()) { all, next -> if (all.lastOrNull() == next) all else all + next }
    }
}

private fun TileWithdrawal.standing() = if (until == null) seq else standing_seq

private fun TileWithdrawal.holds(hide: TileHide): Boolean {
    if (standing() >= hide.place) return true
    val end = until?.toInstant() ?: return false
    return hide.until != null && end >= hide.until && seq >= hide.place
}
