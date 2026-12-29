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
    val values = refs.map { ref -> held(ref)?.let { valueLine(it, now) } ?: return null }
    return LookRows(refs = refs, values = Buffer().write(values.joinToString("\n").encodeUtf8().sha256()).readLong())
}

private fun valueLine(element: Element, now: Instant): String? {
    val observed = element.observed_at?.toInstant() ?: return null
    val away = element.accessory?.seen_at != null
    val battery = element.battery ?: element.accessory?.battery
    if (battery == null && !away) return null
    val off = away || now >= observed + (element.valid_for?.toDuration() ?: Duration.ZERO)
    val level = battery?.let { (it.level * PERCENT).roundToInt() }
    return listOf(level?.toString().orEmpty(), (battery?.charging == true).digit, off.digit).joinToString(":")
}

private const val PERCENT = 100

private val Boolean.digit: String get() = if (this) "1" else "0"
