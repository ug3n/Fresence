package app.fresence.model

import fresence.content.v1.FieldValue
import fresence.content.v1.InputFailure
import fresence.content.v1.InputValue
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileInput
import fresence.content.v1.TileRecord
import fresence.content.v1.TileRecords
import fresence.content.v1.TileRenewal
import fresence.content.v1.TileWithdrawal
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import com.squareup.wire.Instant as WireInstant

// The rules of tile.proto that all devices have to reckon alike; protocol/tests/cases/tile-* holds them for Go too.

class HeldDrawing(val device: ByteString, val drawing: TileDrawing? = null, val renewal: TileRenewal? = null, val withdrawal: TileWithdrawal? = null)

/** [factsAt] is TileRenewal.facts_at of the renewal the drawing got. */
data class ShownDrawing(val device: ByteString, val drawing: TileDrawing, val factsAt: Map<String, WireInstant> = emptyMap())

/** The drawing every viewer picks out of what the owner's devices hold in the room, with its renewal applied. */
fun shownDrawing(held: List<HeldDrawing>, now: Instant): ShownDrawing? {
    val withdrawals = held.mapNotNull { it.withdrawal }
    return held.mapNotNull { it.shown() }
        .filter { shown -> withdrawals.none { it.covers(shown.drawing.seq, now) } }
        .maxWithOrNull(
            compareBy<ShownDrawing> { it.drawing.seq }
                .thenBy { it.drawing.upto.toULong() }
                .thenBy(byTime) { it.drawing.valid_until }
                .thenByDescending { it.device },
        )
}

private fun TileWithdrawal.covers(seq: Long, now: Instant) = seq <= if (until.let { it == null || it.toInstant() > now }) this.seq else standing_seq

private fun HeldDrawing.shown(): ShownDrawing? {
    if (drawing == null) return null
    if (renewal == null || !drawing.takes(renewal)) return ShownDrawing(device, drawing)
    val renewed = drawing.copy(seq = renewal.seq, upto = renewal.upto, starts = renewal.starts, valid_until = renewal.valid_until)
    return ShownDrawing(device, renewed, renewal.facts_at)
}

private fun TileDrawing.takes(renewal: TileRenewal) = renewal.rev == rev && renewal.starts.size == starts.size &&
    compareValuesBy(renewal.seq to renewal.upto, seq to upto, { it.first }, { it.second.toULong() }) >= 0

data class ShownMoment(val moment: Int, val old: Boolean)

/** What of the drawing on show a viewer draws at server time [now]. */
fun TileDrawing.momentAt(now: Instant): ShownMoment = ShownMoment(
    moment = starts.indexOfLast { it.toInstant() <= now }.coerceAtLeast(0),
    old = valid_until?.let { now >= it.toInstant() } ?: true,
)

/** An input over all devices. A failure stays beside a later value; [failed] says that it is the later one. */
data class InputReading(
    val value: InputValue? = null,
    val valueDevice: ByteString? = null,
    val failure: InputFailure? = null,
    val failureDevice: ByteString? = null,
    val failed: Boolean = false,
)

fun mergeInputs(inputs: List<TileInput>, asked: Long): InputReading {
    val present = inputs.filter { it.asked == asked }
    val value = present.filter { it.value_ != null }.latest { it.value_?.at }
    val failure = present.filter { it.failure != null }.latest { it.failure?.at }
    fun afterValue(at: WireInstant?) = value == null || byTime.compare(at, value.value_?.at) > 0
    val failed = failure != null && afterValue(failure.failure?.at)
    val since = present.mapNotNull { it.failure }.filter { afterValue(it.at) }
        .flatMap { listOfNotNull(it.at, it.since) }.filter(::afterValue).minWithOrNull(byTime)
    return InputReading(
        value = value?.value_,
        valueDevice = value?.device,
        failure = failure?.failure?.let { if (failed) it.copy(since = since) else it },
        failureDevice = failure?.device,
        failed = failed,
    )
}

private fun List<TileInput>.latest(at: (TileInput) -> WireInstant?): TileInput? = maxWithOrNull(compareBy(byTime, at).thenByDescending { it.device })

/** No time in the object is later than the server's time when it leaves the device, so a fast clock blocks no later read. */
fun TileInput.leavingAt(now: Instant): TileInput = copy(
    value_ = value_?.let { it.copy(at = it.at?.earlierThan(now)) },
    failure = failure?.let { it.copy(at = it.at?.earlierThan(now), since = it.since?.earlierThan(now)) },
)

private fun WireInstant.earlierThan(now: Instant): WireInstant = now.toWire().let { if (byTime.compare(this, it) <= 0) this else it }

/**
 * [TileInput.asked]. [settings] are the values the input's functions get, defaults of the program included; [computer] is
 * the one the line belongs to, null for an address and a line any computer may run.
 */
fun askedOf(part: String, line: String, settings: Map<String, FieldValue>, computer: ByteString? = null): Long {
    val asked = Buffer().sized(part.encodeUtf8()).sized(line.encodeUtf8())
    for ((name, value) in settings.mapKeys { it.key.encodeUtf8() }.entries.sortedBy { it.key }) {
        val (kind, bytes) = value.kindAndBytes()
        asked.sized(name).writeByte(kind).sized(bytes)
    }
    computer?.let(asked::sized)
    return Buffer().write(asked.readByteString().sha256()).readLong()
}

private fun FieldValue.kindAndBytes(): Pair<Int, ByteString> = listOfNotNull(
    number?.let { 1 to Buffer().writeLong((it + 0.0).toRawBits()) },
    text?.let { 2 to Buffer().writeUtf8(it) },
    choice?.let { 3 to Buffer().writeUtf8(it) },
    on?.let { 4 to Buffer().writeByte(if (it) 1 else 0) },
    date?.let { 5 to Buffer().writeInt(it.year).writeInt(it.month).writeInt(it.day) },
    time?.let { 6 to Buffer().writeInt(it) },
    place?.let { 7 to Buffer().sized(it.name.encodeUtf8()).sized(it.area.encodeUtf8()).writeInt(it.lat_e4).writeInt(it.lon_e4) },
    picture?.let { 8 to Buffer().write(it.media_id) },
    key?.let { 9 to Buffer().writeUtf8(it) },
).firstOrNull()?.let { (kind, bytes) -> kind to bytes.readByteString() } ?: (0 to ByteString.EMPTY)

private fun Buffer.sized(part: ByteString): Buffer = writeInt(part.size).write(part)

/** The records of one tile over all its objects, by `at`, then id. Deleted ones stay in the result. */
fun mergeRecords(objects: List<TileRecords>): List<TileRecord> = objects.sortedBy { it.device }.flatMap { it.records }
    .groupBy { it.id }.values
    .map { versions -> versions.maxWith(compareBy(byTime) { it.edited_at }) }
    .sortedWith(compareBy<TileRecord, WireInstant?>(byTime) { it.at }.thenBy { it.id })

/** What a room and `share` for it get of the joined records of a tile. A friend's act that names no room goes to none. */
fun roomRecords(records: List<TileRecord>, room: ByteString): List<TileRecord> = records.filter {
    !it.deleted && if (it.room.size == 0) it.by_.size == 0 else it.room == room
}

/** The `edited_at` of a new version; [replaced] is null for a record a fold made. */
fun editedAt(now: Instant, replaced: Instant?): Instant = maxOf(now, replaced?.plus(1.milliseconds) ?: now)

/** The id of the record a friend's touch becomes. */
fun foldedRecordId(room: ByteString, device: ByteString, round: Int, n: Long): ByteString =
    Buffer().sized(room).sized(device).writeInt(round).writeLong(n).readByteString().sha256().substring(0, 16)
