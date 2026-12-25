@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import app.fresence.protocol.ProtocolJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class InspectedTile(
    @SerialName("device") val device: String? = null,
    @SerialName("this_device") val thisDevice: Boolean? = null,
    @SerialName("own") val own: Boolean? = null,
    @SerialName("grid") val grid: String,
    @SerialName("index") val index: Int,
    @SerialName("type") val type: String,
    @SerialName("shown_type") val shownType: String? = null,
    @SerialName("form") val form: String? = null,
    @SerialName("source") val source: String? = null,
    @SerialName("background") val background: String? = null,
    @SerialName("place") val place: String,
    @SerialName("dimmed") val dimmed: Boolean = false,
    @SerialName("access") val access: String? = null,
    @SerialName("opens") val opens: Boolean = false,
    @SerialName("photo") val photo: InspectedMedia? = null,
    @SerialName("clip") val clip: InspectedMedia? = null,
    @SerialName("bounds") val bounds: List<Int> = emptyList(),
    @SerialName("pointed") val pointed: Boolean = false,
) {
    val rect: Rect get() = if (bounds.size == 4) Rect(bounds[0].toFloat(), bounds[1].toFloat(), bounds[2].toFloat(), bounds[3].toFloat()) else Rect.Zero
}

@Serializable
data class InspectedMedia(
    @SerialName("id") val id: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("file") val file: Boolean = false,
    @SerialName("unavailable") val unavailable: Boolean = false,
)

data class InspectedDevice(val id: String, val thisDevice: Boolean, val own: Boolean)

@Serializable
class InspectedScreen(@SerialName("width") val width: Int, @SerialName("height") val height: Int, @SerialName("tiles") val tiles: List<InspectedTile>)

private val ScreenJson = ProtocolJson

fun InspectedScreen.json(): String = ScreenJson.encodeToString(InspectedScreen.serializer(), this)

class TileInspector {
    private class Entry(var tile: InspectedTile, var coordinates: LayoutCoordinates? = null)

    private val entries = mutableSetOf<Entry>()
    private var root: LayoutCoordinates? = null

    fun root(): Modifier = Modifier.onPlaced { root = it }

    fun snapshot(): List<InspectedTile> {
        val root = root?.takeIf { it.isAttached } ?: return emptyList()
        return entries.mapNotNull { entry ->
            val coordinates = entry.coordinates?.takeIf { it.isAttached } ?: return@mapNotNull null
            val bounds = root.localBoundingBoxOf(coordinates, clipBounds = true).takeIf { it.width > 0 && it.height > 0 } ?: return@mapNotNull null
            entry.tile.copy(bounds = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).map { it.toInt() })
        }.sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] }))
    }

    @Composable
    fun tracked(tile: InspectedTile): Modifier {
        val entry = remember { Entry(tile) }
        SideEffect { entry.tile = tile }
        DisposableEffect(entry) {
            entries.add(entry)
            onDispose { entries.remove(entry) }
        }
        return remember(entry) { Modifier.onPlaced { entry.coordinates = it } }
    }
}

val LocalTileInspector = staticCompositionLocalOf<TileInspector?> { null }

val LocalInspectedDevice = staticCompositionLocalOf<InspectedDevice?> { null }

fun List<InspectedTile>.tileAt(point: Offset): Int? =
    indices.filter { this[it].rect.contains(point) }.minByOrNull { this[it].rect.width * this[it].rect.height }
