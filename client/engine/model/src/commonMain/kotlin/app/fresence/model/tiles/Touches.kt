package app.fresence.model.tiles

import app.fresence.model.fits
import app.fresence.protocol.TILE_CODE_MAX_BYTES
import app.fresence.protocol.TILE_CODE_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_DRAWING_STATE_MAX_BYTES
import app.fresence.protocol.TILE_KNOBS_MAX
import app.fresence.protocol.TILE_OWNER_TOUCH_HOLD_MILLIS
import app.fresence.protocol.TILE_SHARED_DATA_MAX_BYTES
import app.fresence.protocol.TILE_SHARED_MAX_BYTES
import app.fresence.protocol.TILE_SNAPSHOT_MAX_BYTES
import app.fresence.protocol.TILE_STROKE_MAX_BYTES
import app.fresence.protocol.TILE_TOUCHES_MAX
import app.fresence.protocol.TILE_TOUCHES_MAX_BYTES
import app.fresence.protocol.TILE_TOUCH_AHEAD_MAX_SECONDS
import app.fresence.protocol.TILE_VIEW_MAX_BYTES
import com.squareup.wire.ProtoAdapter
import fresence.content.v1.Content
import fresence.content.v1.TileFolded
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import fresence.content.v1.TileTouch
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val HOLD = TILE_OWNER_TOUCH_HOLD_MILLIS.milliseconds
private val AHEAD = TILE_TOUCH_AHEAD_MAX_SECONDS.seconds
private const val QUEUED = Long.MAX_VALUE

class HeldTouches(val author: ByteString, val device: ByteString, val touches: List<TileTouch>, val place: Long? = null, val at: Instant? = null)

class OrderedTouch(val author: ByteString, val device: ByteString, val touch: TileTouch, val place: Long)

class Waiting(val run: List<OrderedTouch>, val used: List<OrderedTouch>)

class LogHead(val seq: Long, val at: Instant)

fun interface TileReplay {
    /** Null when nothing can be shown: the program does not start, or a viewer cannot run a touch. */
    suspend fun stateAfter(state: TileState, touches: List<OrderedTouch>, owner: ByteString, zoneMinutes: Int): TileState?
}

fun waitingTouches(snapshot: TileSnapshot, held: List<HeldTouches>): Waiting {
    val run = ArrayList<OrderedTouch>()
    val used = ArrayList<OrderedTouch>()
    for (list in held) {
        val mark = snapshot.markOf(list.device)
        fun ordered(touch: TileTouch) = OrderedTouch(list.author, list.device, touch, placeOf(touch, list.place))
        val (open, covered) = list.touches.partition { it.n.toULong() > mark }
        val first = open.distinctBy { it.n }.sortedBy { it.n.toULong() }
        covered.mapTo(used, ::ordered)
        first.drop(TILE_TOUCHES_MAX).mapTo(used, ::ordered)
        for (touch in first.take(TILE_TOUCHES_MAX)) {
            (if (counts(touch, snapshot, list)) run else used) += ordered(touch)
        }
    }
    run.sortWith(compareBy<OrderedTouch> { it.place }.thenBy { it.device }.thenBy { it.touch.n.toULong() })
    return Waiting(run, used)
}

suspend fun shownState(snapshot: TileSnapshot, held: List<HeldTouches>, owner: ByteString, replay: TileReplay): TileState? =
    replay.after(snapshot, waitingTouches(snapshot, held).run, owner)

// A prefix of the order only, so that folding does not move what anyone sees.
suspend fun foldTouches(snapshot: TileSnapshot, held: List<HeldTouches>, head: LogHead, owner: ByteString, replay: TileReplay): TileSnapshot? {
    val waiting = waitingTouches(snapshot, held)
    val cut = waiting.run.indexOfFirst { it.place == QUEUED || (it.author == owner && it.touch.madeAfter(head.at - HOLD)) }
    val taken = if (cut < 0) waiting.run else waiting.run.take(cut)
    val leftFrom = waiting.run.drop(taken.size).groupBy { it.device }.mapValues { (_, left) -> left.minOf { it.touch.n.toULong() } }
    val marks = snapshot.folded.associate { it.device to it.n.toULong() }.toMutableMap()
    var moved = false
    for (gone in taken + waiting.used) {
        val n = gone.touch.n.toULong()
        if (n >= (leftFrom[gone.device] ?: ULong.MAX_VALUE) || n <= (marks[gone.device] ?: 0uL)) continue
        marks[gone.device] = n
        moved = true
    }
    if (!moved) return null
    val state = replay.after(snapshot, taken, owner) ?: return null
    return snapshot.copy(
        upto = head.seq,
        folded = marks.entries.sortedBy { it.key }.map { TileFolded(device = it.key, n = it.value.toLong()) },
        state = state.keys,
        acted_at = state.acted_at,
    )
}

private suspend fun TileReplay.after(snapshot: TileSnapshot, touches: List<OrderedTouch>, owner: ByteString): TileState? =
    stateAfter(TileState(keys = snapshot.state, acted_at = snapshot.acted_at), touches, owner, snapshot.zone_minutes)

/** Of equals the later in the log wins. */
fun compareRank(one: TileSnapshot, other: TileSnapshot): Int = compareValuesBy(one, other, { it.round.toUInt() }, { it.upto.toULong() }, { it.seq })

// Time is the floor, so a device that lost the earlier rounds still moves forward.
fun roundAfter(held: TileSnapshot?, at: Instant): Int = maxOf((held?.round?.toUInt() ?: 0u) + 1u, at.epochSeconds.toUInt()).toInt()

fun TileTouches.stamped(logged: TileTouches?, place: Long): TileTouches {
    val landed = logged?.touches?.associate { it.n to (it.seq.takeIf { seq -> seq in 1..<place } ?: place) } ?: return this
    return copy(touches = touches.map { touch -> if (touch.seq != 0L) touch else landed[touch.n]?.let { touch.copy(seq = it) } ?: touch })
}

// Only a state from the log may drop a touch: a queued one can still lose to a state made without it.
fun TileTouches.uncoveredBy(logged: TileSnapshot?, device: ByteString): TileTouches {
    if (logged == null) return this
    val mark = logged.markOf(device)
    return copy(touches = touches.filter { it.n.toULong() > mark && it.round.toUInt() >= logged.round.toUInt() })
}

fun TileTouches.touched(shown: TileSnapshot, device: ByteString, act: String, at: Instant, number: Double? = null, text: String? = null): TileTouches? {
    val mark = shown.markOf(device)
    if (touches.count { it.n.toULong() > mark && it.round == shown.round } >= TILE_TOUCHES_MAX) return null
    if (text != null && text.encodeUtf8().size > TILE_STROKE_MAX_BYTES) return null
    // Time is the floor: a device that left the room forgot its earlier numbers.
    val last = maxOf(mark, touches.maxOfOrNull { it.n.toULong() } ?: 0uL, at.epochSeconds.toULong() - 1uL)
    val touch = TileTouch(
        n = (last + 1uL).toLong(),
        at = com.squareup.wire.ofEpochSecond(at.epochSeconds, at.nanosecondsOfSecond.toLong()),
        round = shown.round,
        act = act,
        number = number,
        text = text,
    )
    return copy(touches = touches + touch).takeIf { TileTouches.ADAPTER.encodedSize(it) <= TILE_TOUCHES_MAX_BYTES }
}

fun tileBodyFits(content: Content): Boolean {
    content.tile_view?.let { return it.fits() }
    content.tile_snapshot?.let {
        return TileSnapshot.ADAPTER.encodedSize(it) <= TILE_SNAPSHOT_MAX_BYTES &&
            structSize(it.state) <= TILE_DRAWING_STATE_MAX_BYTES && structSize(it.data_) <= TILE_SHARED_DATA_MAX_BYTES &&
            structSize(it.shared) <= TILE_SHARED_MAX_BYTES
    }
    content.tile_touches?.let { return TileTouches.ADAPTER.encodedSize(it) <= TILE_TOUCHES_MAX_BYTES }
    content.tile_drawing?.let { return it.fits() }
    return true
}

// The knobs of an older custom tile are not counted: only a view with a packed program is a ProgramTile's.
private fun TileView.fits(): Boolean = TileView.ADAPTER.encodedSize(this) <= TILE_VIEW_MAX_BYTES &&
    code.encodeUtf8().size <= TILE_CODE_MAX_BYTES && packed.size <= TILE_CODE_MAX_PACKED_BYTES &&
    (packed.size == 0 || (knobs?.size ?: 0) <= TILE_KNOBS_MAX)

private fun structSize(struct: Map<String, *>?): Int = struct?.let { ProtoAdapter.STRUCT_MAP.encodedSize(it) } ?: 0

private fun TileSnapshot.markOf(device: ByteString): ULong = folded.firstOrNull { it.device == device }?.n?.toULong() ?: 0uL

private fun placeOf(touch: TileTouch, entry: Long?): Long = touch.seq.takeIf { it > 0 && (entry == null || it < entry) } ?: entry ?: QUEUED

private fun TileTouch.instant(): Instant? = at?.let { Instant.fromEpochSeconds(it.getEpochSecond(), it.getNano()) }

private fun TileTouch.madeAfter(moment: Instant): Boolean = instant()?.let { it > moment } == true

private fun counts(touch: TileTouch, snapshot: TileSnapshot, list: HeldTouches): Boolean {
    val at = touch.instant() ?: return false
    val ahead = list.at?.let { at > it + AHEAD } == true
    return touch.round == snapshot.round && !ahead && (touch.text?.encodeUtf8()?.size ?: 0) <= TILE_STROKE_MAX_BYTES
}
