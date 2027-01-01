package app.fresence.model

import app.fresence.protocol.ACCOUNT_RECORDS_MAX_BYTES
import app.fresence.protocol.ACCOUNT_RECORDS_MAX_OBJECTS
import app.fresence.protocol.TILE_ART_GLYPH_SETS_MAX
import app.fresence.protocol.TILE_ART_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_ART_MAX_UNPACKED_BYTES
import app.fresence.protocol.TILE_ART_PICTURES_MAX
import app.fresence.protocol.TILE_ASKED_MAX_BYTES
import app.fresence.protocol.TILE_CODE_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_CODE_MAX_UNPACKED_BYTES
import app.fresence.protocol.TILE_FRIEND_RECORDS_PER_DAY
import app.fresence.protocol.TILE_INPUT_MAX_BYTES
import app.fresence.protocol.TILE_KNOBS_MAX
import app.fresence.protocol.TILE_MOMENTS_MAX
import app.fresence.protocol.TILE_RECORDS_MAX_BYTES
import app.fresence.protocol.TILE_RECORDS_OBJECT_MAX_BYTES
import app.fresence.protocol.TILE_RECORD_FIELDS_MAX
import app.fresence.protocol.TILE_RECORD_TEXT_MAX_CHARS
import app.fresence.protocol.TILE_SOURCE_MAX_BYTES
import fresence.content.v1.FieldValue
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import fresence.content.v1.TileInput
import fresence.content.v1.TileRecord
import fresence.content.v1.TileSetup
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Instant

private const val DAY_SECONDS = 86_400L

fun TileDrawing.fits(): Boolean = art.size <= TILE_ART_MAX_PACKED_BYTES && starts.size in 1..TILE_MOMENTS_MAX &&
    starts.zipWithNext().all { (one, next) -> byTime.compare(one, next) < 0 }

fun TileArt.fits(starts: Int): Boolean = TileArt.ADAPTER.encodedSize(this) <= TILE_ART_MAX_UNPACKED_BYTES &&
    sizes.all { it.later.size == starts - 1 } &&
    glyphs.size <= TILE_ART_GLYPH_SETS_MAX && pictures.size <= TILE_ART_PICTURES_MAX

/** The sizes of tile.js packed and unpacked; a TileView has no source. */
fun programFits(packed: Int, unpacked: Int, source: String): Boolean = packed <= TILE_CODE_MAX_PACKED_BYTES &&
    unpacked <= TILE_CODE_MAX_UNPACKED_BYTES && source.encodeUtf8().size <= TILE_SOURCE_MAX_BYTES

fun TileSetup.fits(): Boolean = knobs.size <= TILE_KNOBS_MAX && settings.values.all { it.fitsTouch() }

fun TileInput.fits(): Boolean = TileInput.ADAPTER.encodedSize(this) <= TILE_INPUT_MAX_BYTES

fun FieldValue.fitsTouch(): Boolean = FieldValue.ADAPTER.encodedSize(this) <= TILE_ASKED_MAX_BYTES

fun TileRecord.fits(): Boolean = fields.size <= TILE_RECORD_FIELDS_MAX &&
    fields.values.all { it.text.orEmpty().codePointLength() <= TILE_RECORD_TEXT_MAX_CHARS }

internal fun String.codePointLength(): Int = length - zipWithNext().count { (one, next) -> one.isHighSurrogate() && next.isLowSurrogate() }

enum class RecordsBound { ACCOUNT, TILE, OBJECT }

/** The bound a write would pass, by the sizes after it. At [RecordsBound.OBJECT] the record goes to the next part. */
fun boundOfRecords(objectBytes: Int, tileBytes: Int, accountBytes: Int, accountObjects: Int): RecordsBound? = when {
    accountBytes > ACCOUNT_RECORDS_MAX_BYTES || accountObjects > ACCOUNT_RECORDS_MAX_OBJECTS -> RecordsBound.ACCOUNT
    tileBytes > TILE_RECORDS_MAX_BYTES -> RecordsBound.TILE
    objectBytes > TILE_RECORDS_OBJECT_MAX_BYTES -> RecordsBound.OBJECT
    else -> null
}

/** Deleted records count too, over the UTC day of the touch, so that all devices of the owner count alike. */
fun friendMayAdd(records: List<TileRecord>, by: ByteString, at: Instant): Boolean {
    val day = at.epochSeconds.floorDiv(DAY_SECONDS)
    return records.count { it.by_ == by && it.at?.getEpochSecond()?.floorDiv(DAY_SECONDS) == day } < TILE_FRIEND_RECORDS_PER_DAY
}
