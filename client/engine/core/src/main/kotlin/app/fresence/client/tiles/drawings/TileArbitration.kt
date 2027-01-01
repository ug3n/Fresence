package app.fresence.client.tiles.drawings

import app.fresence.client.store.unpackedArt
import app.fresence.model.HeldDrawing
import app.fresence.model.renewed
import app.fresence.model.shownDrawing
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileRenewal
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

    /** In place of [drawingDue] while this device's own drawing is on show, `next` draws the same and its ages or times moved. */
    fun renewalDue(next: TileDrawing): TileRenewal? {
        val shown = shownDrawing(held, now)?.takeIf { it.device == device } ?: return null
        val drawing = shown.drawing
        if (next.readsLess(drawing) || next.format != drawing.format) return null
        val passed = drawing.passedBefore(next) ?: return null
        val old = unpackedArt(drawing.art) ?: return null
        val new = unpackedArt(next.art) ?: return null
        if (next.starts.indices.any { old.shownAt(passed + it) != new.shownAt(it) }) return null
        val starts = drawing.starts.take(passed) + next.starts
        val ages = new.facts.mapNotNull { fact -> fact.at?.let { fact.name to it } }.toMap()
        val aged = old.facts.renewed(shown.factsAt).any { fact -> ages[fact.name].let { it != null && it != fact.at } }
        // The start at `passed` is when `next` was drawn, which is no news.
        val moved = (passed + 1 until starts.size).any { starts[it] != drawing.starts[it] }
        if (!aged && !moved && next.valid_until == drawing.valid_until) return null
        return TileRenewal(
            tile = next.tile,
            rev = drawing.rev,
            seq = next.seq,
            upto = next.upto,
            starts = starts,
            valid_until = next.valid_until,
            facts_at = ages,
        )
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

    private fun TileDrawing.readsLess(other: TileDrawing) = seq < other.seq || seq == other.seq && upto.toULong() < other.upto.toULong()

    // Moments that passed stay in front, since a renewal has as many starts as its drawing.
    private fun TileDrawing.passedBefore(next: TileDrawing): Int? {
        val passed = starts.size - next.starts.size
        val first = next.starts.firstOrNull()?.toInstant() ?: return null
        return passed.takeIf { it >= 0 && starts.take(it).none { start -> start.toInstant() > first } }
    }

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
