package app.fresence.model.scene

import app.fresence.model.toDuration
import app.fresence.model.toInstant
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import fresence.content.v1.Widget
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Instant

val Widget.hasLook: Boolean get() = scene?.ref == null && drawn?.ref != null

/** The readings a look of this tile is drawn from, in the order of its rows; null for a kind that has no look yet. */
val Widget.lookRefs: List<ElementRef>?
    get() = battery?.let { tile -> tile.devices.map { ElementRef(element = "battery", device = it) } + tile.accessories }?.takeIf { it.isNotEmpty() }

/**
 * The rows with the hash of what `held` has for them at `now`, by server time. The drawer writes it into a drawing and a
 * viewer compares it with its own; null while a row has no reading, and then no drawing covers the tile.
 */
fun lookRows(refs: List<ElementRef>, now: Instant, held: (ElementRef) -> Element?): LookRows? {
    val values = refs.map { ref -> held(ref)?.lookValue(now)?.line ?: return null }
    return LookRows(refs = refs, values = Buffer().write(values.joinToString("\n").encodeUtf8().sha256()).readLong())
}

/** What a look gets of one row, and all that its hash covers; `level` is in percent, null for a device that is off and left none. */
class LookValue(val level: Int?, val charging: Boolean, val off: Boolean) {
    internal val line get() = listOf(level?.toString().orEmpty(), charging.digit, off.digit).joinToString(":")
}

fun Element.lookValue(now: Instant): LookValue? {
    val observed = observed_at?.toInstant() ?: return null
    val away = accessory?.seen_at != null
    val charge = battery ?: accessory?.battery
    if (charge == null && !away) return null
    val off = away || now >= observed + (valid_for?.toDuration() ?: Duration.ZERO)
    return LookValue(charge?.let { (it.level * PERCENT).roundToInt() }, charge?.charging == true, off)
}

/** The sizes a battery tile of so many rows is offered in. */
fun batteryTileSizes(rows: Int): List<TileSize> = when (rows) {
    1, 2 -> listOf(TileSize(1, 1), TileSize(2, 1))
    3 -> listOf(TileSize(2, 2))
    4 -> listOf(TileSize(2, 2), TileSize(4, 1))
    else -> emptyList()
}

private const val PERCENT = 100

private val Boolean.digit: String get() = if (this) "1" else "0"
