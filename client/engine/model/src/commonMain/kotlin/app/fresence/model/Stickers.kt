package app.fresence.model

import fresence.content.v1.Hidden
import fresence.content.v1.HiddenOf
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Photo
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.Buffer
import okio.ByteString
import okio.IOException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

const val STICKER_MAX_BYTES = 4 * 1024
const val ANSWER_MAX_BYTES = 4 * 1024
const val STICKER_GRID = 1000

// Stroke points reach past the grid to the edges of the sticker's square: the grid spans the square inset by
// STICKER_INSET (:card) on every side, 0.13 / 0.74 of the grid.
const val STICKER_BLEED = 176
val StrokeGrid = -STICKER_BLEED..STICKER_GRID + STICKER_BLEED
const val STICKER_ID_BYTES = 16
const val STICKERS_PER_ROOM = 10
const val STICKERS_PER_AUTHOR = 10
const val HIDDEN_MAX_IDS = 1024
const val STROKE_MAX_WIDTH = 100
const val STICKER_TEXT_MAX_TILT = 180
val EXCHANGE_MAX_LIFE = 7.days

private const val MEDIA_KEY_BYTES = 32
private const val SIMPLIFY_TOLERANCE = 1.0
private const val VARINT_MAX_BYTES = 5
private const val VARINT_PAYLOAD = 0x7f
private const val VARINT_MORE = 0x80
private const val VARINT_SHIFT = 7
private const val RGB_MAX = 0xFFFFFF
private const val GREY_CHROMA = 0x30
private const val HUE_TURN = 360f
private const val HUE_SIXTH = 60f

val InkRgb: Map<Ink, Int> = mapOf(
    Ink.INK_BLACK to 0x202124,
    Ink.INK_BLUE to 0x1A62D6,
    Ink.INK_RED to 0xD32F2F,
    Ink.INK_GREEN to 0x1E8E3E,
)

val StickerItem.rgb: Int? get() = color?.takeIf { it in 0..RGB_MAX }

// An alpha byte is dropped, so an ARGB value is accepted as it is.
fun StickerItem.painted(argb: Int?): StickerItem {
    if (argb == null) return this
    val rgb = argb and RGB_MAX
    return copy(ink = nearestInk(rgb), color = rgb)
}

// By hue, with every grey taken for black: by plain colour distance white would land on green.
fun nearestInk(rgb: Int): Ink {
    if (chroma(rgb) < GREY_CHROMA) return Ink.INK_BLACK
    val hue = hue(rgb)
    return InkRgb.filterKeys { it != Ink.INK_BLACK }.minBy { (_, ink) ->
        val apart = abs(hue - hue(ink))
        minOf(apart, HUE_TURN - apart)
    }.key
}

private fun channels(rgb: Int): Triple<Int, Int, Int> = Triple(rgb shr 16 and 0xff, rgb shr 8 and 0xff, rgb and 0xff)

private fun chroma(rgb: Int): Int {
    val (red, green, blue) = channels(rgb)
    return maxOf(red, green, blue) - minOf(red, green, blue)
}

private fun hue(rgb: Int): Float {
    val (red, green, blue) = channels(rgb)
    val chroma = chroma(rgb).toFloat()
    val sixths = when (maxOf(red, green, blue)) {
        red -> (green - blue) / chroma
        green -> (blue - red) / chroma + 2
        else -> (red - green) / chroma + 4
    }
    return (sixths * HUE_SIXTH + HUE_TURN) % HUE_TURN
}

data class GridPoint(val x: Int, val y: Int)

data class Stroke(val width: Int, val points: List<GridPoint>)

fun stickerKey(room: RoomId, id: ByteString): String = "${room.bytes.hex()}/${id.hex()}"

fun StickerStack.canTear(viewer: AccountId, owner: AccountId): Boolean {
    val top = shown.lastOrNull()
    if (owner == viewer) return top != null
    return top?.author == viewer || waiting.any { it.author == viewer }
}

fun stickerSize(sticker: Sticker): Int = Sticker.ADAPTER.encodedSize(sticker)

fun stickerOf(bytes: ByteString): Sticker? {
    if (bytes.size > STICKER_MAX_BYTES) return null
    val sticker = try {
        Sticker.ADAPTER.decode(bytes)
    } catch (_: IOException) {
        return null
    } catch (_: IllegalStateException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    return sticker.takeIf { it.isValid() }
}

// A sender that must recognise its note in the feed before the send returns brings the id itself; zeros stand for none.
fun Sticker.idOr(mint: () -> ByteString): ByteString = id.takeIf { own -> own.size == STICKER_ID_BYTES && own.toByteArray().any { it != 0.toByte() } } ?: mint()

fun Sticker.isValid(): Boolean = id.size == STICKER_ID_BYTES &&
    made_at != null &&
    paper != Paper.PAPER_UNSPECIFIED &&
    owner_items in items.indices &&
    items.all { it.isValid() } &&
    stickerSize(this) <= STICKER_MAX_BYTES

private fun StickerItem.isValid(): Boolean {
    if (ink == Ink.INK_UNSPECIFIED) return false
    val packed = strokes
    val written = text
    return when {
        packed != null -> unpackStrokes(packed)?.isNotEmpty() == true
        written != null -> written.isValid()
        else -> false
    }
}

private fun StickerText.isValid(): Boolean =
    text.isNotBlank() && x in 0..STICKER_GRID && y in 0..STICKER_GRID && size in 1..STICKER_GRID && abs(tilt) <= STICKER_TEXT_MAX_TILT

data class ExchangeAnswer(val photo: Photo, val at: Instant, val pending: Boolean)

data class StickerExchange(val senderPhoto: Photo, val answer: ExchangeAnswer? = null) {
    val opened: Boolean get() = answer?.pending == false
}

data class StuckSticker(val sticker: Sticker, val author: AccountId, val at: Instant, val pending: Boolean, val exchange: StickerExchange? = null)

// The photos of the exchange the viewer's device may hold. The sender's stays out while it is closed to the viewer: the
// server would answer that there is no such photo.
fun StuckSticker.photosFor(viewer: AccountId): List<Photo> {
    val held = exchange ?: return emptyList()
    return listOfNotNull(held.senderPhoto.takeIf { author == viewer || held.opened }, held.answer?.photo)
}

data class StickerStack(val shown: List<StuckSticker> = emptyList(), val waiting: List<StuckSticker> = emptyList())

private class Counted(val stuck: StuckSticker, val target: AccountId, val first: Long, val position: Int, val forwarded: Boolean)

fun hiddenIds(entries: List<FeedEntry>, owner: AccountId): Map<AccountId, Set<ByteString>> = entries.filter { it.author == owner }
    .flatMap { it.content.hidden?.authors.orEmpty() }
    .groupBy({ AccountId(it.author) }, { it.ids })
    .mapValues { (_, ids) -> ids.flatten().toSet() }

val Hidden.size: Int get() = authors.sumOf { it.ids.size }

// Null when the op already holds HIDDEN_MAX_IDS ids. Groups and ids of other kinds stay as they are.
fun Hidden.with(author: AccountId, id: ByteString): Hidden? {
    val group = authors.firstOrNull { it.author == author.bytes }
    if (group != null && id in group.ids) return this
    if (size >= HIDDEN_MAX_IDS) return null
    if (group == null) return copy(authors = authors + HiddenOf(author = author.bytes, ids = listOf(id)))
    return copy(authors = authors.map { if (it === group) it.copy(ids = it.ids + id) else it })
}

// Two owner devices that hid ids at the same revision both keep theirs: a lost put is made again over the winner.
fun Hidden.union(other: Hidden?): Hidden = other?.authors.orEmpty().fold(this) { acc, group ->
    group.ids.fold(acc) { next, id -> next.with(AccountId(group.author), id) ?: next }
}

// tombstoned answers whether that author's own signed tombstone of that slot arrived.
fun Hidden.pruned(members: Set<AccountId>, tombstoned: (AccountId, ByteString) -> Boolean): Hidden = copy(
    authors = authors.mapNotNull { group ->
        val author = AccountId(group.author)
        if (author !in members) return@mapNotNull null
        group.copy(ids = group.ids.filterNot { tombstoned(author, it) }).takeIf { it.ids.isNotEmpty() }
    },
)

fun FeedEntry.noteEndsAt(): Instant? {
    val note = content.note ?: return null
    val endsAt = note.ends_at?.toInstant()
    if (note.exchange == null) return endsAt
    val cap = stuckAt(this, note.sticker) + EXCHANGE_MAX_LIFE
    return if (endsAt == null) cap else minOf(endsAt, cap)
}

// Applied before foldStickers, so an ended note takes none of its author's places.
fun List<FeedEntry>.standingAt(now: Instant): List<FeedEntry> {
    fun ended(entry: FeedEntry) = entry.noteEndsAt()?.let { it <= now } == true
    return if (none(::ended)) this else filterNot(::ended)
}

private val Photo.readable: Boolean get() = media_id.size > 0 && key.size == MEDIA_KEY_BYTES

private fun List<FeedEntry>.exchangeOf(note: Note, by: FeedEntry): StickerExchange? {
    val photo = note.exchange?.photo?.takeIf { it.readable } ?: return null
    val answers = mapNotNull { entry ->
        val answer = entry.content.answer ?: return@mapNotNull null
        val named = entry.author.bytes == note.target && answer.author == by.author.bytes && answer.sticker == by.slot
        answer.photo?.photo?.takeIf { named && it.readable }?.let { ExchangeAnswer(it, entry.firstReceivedAt, entry.pending) }
    }
    return StickerExchange(photo, answers.minByOrNull { it.pending })
}

// The stacks of a room by target. members maps each current member to the since_epoch of its current join: a note
// naming another join of its target belongs to an earlier membership.
fun foldStickers(entries: List<FeedEntry>, members: Map<AccountId, Long>): Map<AccountId, StickerStack> {
    val answers = entries.filter { it.content.answer != null }
    val counted = entries.mapIndexedNotNull { position, entry ->
        val note = entry.content.note ?: return@mapIndexedNotNull null
        val sticker = note.sticker ?: return@mapIndexedNotNull null
        val target = AccountId(note.target)
        val valid = entry.author != target && entry.author in members && members[target] == note.target_since_epoch &&
            sticker.id == entry.slot && sticker.isValid()
        if (!valid) return@mapIndexedNotNull null
        val first = if (entry.pending) Long.MAX_VALUE else entry.firstSeq
        val stuck = StuckSticker(sticker, entry.author, stuckAt(entry, sticker), entry.pending, answers.exchangeOf(note, entry))
        Counted(stuck, target, first, position, entry.forwarded)
    }.sortedWith(compareBy({ it.first }, { it.position }))
    return counted.groupBy { it.target }.mapValues { (target, notes) ->
        val hidden = hiddenIds(entries, target)
        val live = notes.groupBy { it.stuck.author }.values.flatMap { own -> own.sortedBy { it.forwarded }.take(STICKERS_PER_AUTHOR) }
            .sortedWith(compareBy({ it.first }, { it.position }))
            .map { it.stuck }
            .filter { hidden[it.author]?.contains(it.sticker.id) != true }
        StickerStack(live.take(STICKERS_PER_ROOM), live.drop(STICKERS_PER_ROOM))
    }
}

private fun stuckAt(entry: FeedEntry, sticker: Sticker?): Instant {
    val repeated = entry.forwarded || entry.seq != entry.firstSeq
    val madeAt = sticker?.made_at?.toInstant()
    return if (repeated && madeAt != null) minOf(entry.firstReceivedAt, madeAt) else entry.firstReceivedAt
}

val StickerStack.full: Boolean get() = shown.size >= STICKERS_PER_ROOM

fun AppModel.stickerStacks(room: RoomId): Map<AccountId, StickerStack> {
    val members = rooms.firstOrNull { it.id == room }?.members ?: return emptyMap()
    return foldStickers(feed[room].orEmpty(), members.associate { it.account to it.sinceEpoch })
}

fun packStrokes(strokes: List<Stroke>): ByteString {
    val out = Buffer()
    var last = GridPoint(0, 0)
    for (stroke in strokes) {
        val points = simplify(stroke.points.filterIndexed { i, point -> i == 0 || point != stroke.points[i - 1] })
        out.writeVarint(stroke.width)
        out.writeVarint(points.size)
        for (point in points) {
            out.writeVarint(zigzag(point.x - last.x))
            out.writeVarint(zigzag(point.y - last.y))
            last = point
        }
    }
    return out.readByteString()
}

// Null when the bytes break the format: a truncated stroke, an empty one, a width out of range or a point off the grid.
fun unpackStrokes(bytes: ByteString): List<Stroke>? {
    val input = Buffer().write(bytes)
    val strokes = mutableListOf<Stroke>()
    var x = 0
    var y = 0
    while (!input.exhausted()) {
        val width = input.readVarint() ?: return null
        val count = input.readVarint() ?: return null
        if (width !in 1..STROKE_MAX_WIDTH || count < 1 || count > input.size) return null
        val points = ArrayList<GridPoint>(count)
        repeat(count) {
            x += unzigzag(input.readVarint() ?: return null)
            y += unzigzag(input.readVarint() ?: return null)
            if (x !in StrokeGrid || y !in StrokeGrid) return null
            points += GridPoint(x, y)
        }
        strokes += Stroke(width, points)
    }
    return strokes
}

// Ramer-Douglas-Peucker: a point within SIMPLIFY_TOLERANCE of the line between its kept neighbours goes.
private fun simplify(points: List<GridPoint>): List<GridPoint> {
    if (points.size < 3) return points
    val keep = BooleanArray(points.size)
    keep[0] = true
    keep[points.lastIndex] = true
    val spans = ArrayDeque(listOf(0 to points.lastIndex))
    while (spans.isNotEmpty()) {
        val (from, to) = spans.removeLast()
        var farthest = -1
        var distance = SIMPLIFY_TOLERANCE
        for (i in from + 1 until to) {
            val d = distanceToSegment(points[i], points[from], points[to])
            if (d > distance) {
                distance = d
                farthest = i
            }
        }
        if (farthest >= 0) {
            keep[farthest] = true
            spans += from to farthest
            spans += farthest to to
        }
    }
    return points.filterIndexed { i, _ -> keep[i] }
}

private fun distanceToSegment(p: GridPoint, a: GridPoint, b: GridPoint): Double {
    val dx = (b.x - a.x).toDouble()
    val dy = (b.y - a.y).toDouble()
    val length = dx * dx + dy * dy
    if (length == 0.0) return hypot((p.x - a.x).toDouble(), (p.y - a.y).toDouble())
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0.0, 1.0)
    return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
}

private fun zigzag(n: Int): Int = (n shl 1) xor (n shr 31)

private fun unzigzag(n: Int): Int = (n ushr 1) xor -(n and 1)

private fun Buffer.writeVarint(value: Int) {
    var rest = value
    while (rest and VARINT_PAYLOAD.inv() != 0) {
        writeByte((rest and VARINT_PAYLOAD) or VARINT_MORE)
        rest = rest ushr VARINT_SHIFT
    }
    writeByte(rest)
}

private fun Buffer.readVarint(): Int? {
    var value = 0
    for (i in 0 until VARINT_MAX_BYTES) {
        if (exhausted()) return null
        val byte = readByte().toInt() and 0xff
        value = value or ((byte and VARINT_PAYLOAD) shl (VARINT_SHIFT * i))
        if (byte and VARINT_MORE == 0) return value
    }
    return null
}
