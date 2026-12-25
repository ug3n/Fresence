package app.fresence.ui

import app.fresence.card.tile.BATTERY_SOURCE
import app.fresence.model.toWire
import app.fresence.uikit.now
import app.fresence.uikit.position
import app.fresence.uikit.resources.loadString
import fresence.content.v1.BatteryTile
import fresence.content.v1.DeviceKind
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import okio.ByteString
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration
import kotlin.time.Instant

internal const val DESKTOP_SOURCE = "cpu"

fun DeviceKind.builtinSources(): List<String> = when (this) {
    DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_TABLET -> listOf("battery", "steps", "sleep", "app")
    DeviceKind.DEVICE_KIND_LAPTOP -> listOf("cpu", "memory", "disk", "battery", "app", "uptime")
    DeviceKind.DEVICE_KIND_DESKTOP -> listOf("cpu", "memory", "disk", "app", "uptime")
    else -> emptyList()
}

class PackTile(val widget: Widget, val label: StringResource? = null)

class PackLayout(val row: List<PackTile>, val detail: List<PackTile>, val texts: Map<String, StringResource> = emptyMap())

class PreviewTrack(val title: String, val artist: String, val art: String, val length: Duration)

class BuiltinPack(
    val id: String,
    val name: StringResource,
    val about: StringResource,
    val phone: PackLayout,
    val desktop: PackLayout,
    val track: PreviewTrack? = null,
)

fun PreviewTrack.media(now: Instant) = Media(
    kind = MediaKind.MEDIA_KIND_MUSIC,
    playing = true,
    title = title,
    artist = artist,
    art_url = art,
    length = length.toWire(),
    position = (length / 3).toWire(),
    position_at = now.toWire(),
)

fun BuiltinPack.layoutFor(sources: List<String>): PackLayout = if (DESKTOP_SOURCE in sources) desktop else phone

val PackLayout.resources: Set<StringResource>
    get() = (row + detail).mapNotNull { it.label }.toSet() + texts.values

fun PackLayout.layout(device: ByteString, text: (StringResource) -> String): Layout {
    fun PackTile.built(): Widget {
        val named = label?.let { widget.copy(label = text(it)) } ?: widget
        val source = named.measure?.ref?.element
        return when {
            source == BATTERY_SOURCE -> named.copy(measure = null, battery = BatteryTile(devices = listOf(device)), forms = emptyList())
            source != null && source in texts -> named.copy(measure = null, text = TextTile(text = text(texts.getValue(source))))
            else -> named
        }
    }
    return Layout(row = row.map { it.built() }, detail = detail.map { it.built() }).withSetIds()
}

suspend fun PackLayout.layout(device: ByteString): Layout = layout(device, resources.associateWith { loadString(it) }::getValue)

private const val SET_ID_HEX = 12

// A ready set built again must equal the one a card already holds, so its ids come from the tiles, not from chance.
internal fun Layout.withSetIds(): Layout = copy(row = row.map { it.withSetId("r") }, detail = detail.map { it.withSetId("d") })

private fun Widget.withSetId(grid: String): Widget = copy(id = grid + copy(id = "").encodeByteString().sha256().hex().take(SET_ID_HEX))
