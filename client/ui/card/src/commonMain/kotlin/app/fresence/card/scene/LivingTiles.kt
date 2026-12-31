@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.scene

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileSize
import fresence.content.v1.TileArt
import fresence.content.v1.Scene as WireScene

fun Map<CanvasSlot, TileArt>.artFor(tile: String, size: TileSize, room: RoomId?, owner: AccountId?): TileArt? =
    this[CanvasSlot(tile, size, room, owner)] ?: if (owner == null) this[CanvasSlot(tile, size)] else null

/** [wire] as it is drawn: [art] holds the whole scene of its size, which stands in for [wire] with no canvas. */
fun drawnScene(wire: WireScene, art: TileArt?): Scene? = art?.sizes?.singleOrNull()?.scene?.let { sceneOf(it, art.outlines, art.glyphs) } ?: sceneOf(wire)

val LocalLivingTiles = staticCompositionLocalOf<LivingTiles?> { null }

val LocalTileActs = staticCompositionLocalOf<TileActs?> { null }

@Stable
internal class LivingTile {
    var distance by mutableFloatStateOf(Float.MAX_VALUE)
}

/** The custom tiles of one card; [owner] is null on the viewer's own. */
@Stable
class LivingTiles(
    private val room: RoomId? = null,
    private val owner: AccountId? = null,
    private val canvases: () -> Map<CanvasSlot, TileArt> = { emptyMap() },
) {
    internal fun canvasArt(tile: String, size: TileSize): TileArt? = canvases().artFor(tile, size, room, owner)

    private val tiles = mutableStateListOf<LivingTile>()
    private val chosen by derivedStateOf { tiles.minByOrNull { it.distance } }

    internal fun join(tile: LivingTile) {
        tiles.add(tile)
    }

    internal fun leave(tile: LivingTile) {
        tiles.remove(tile)
    }

    internal fun plays(tile: LivingTile): Boolean = chosen === tile
}
