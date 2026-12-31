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
    internal fun canvasArt(tile: String, size: TileSize): TileArt? {
        val drawn = canvases()
        return drawn[CanvasSlot(tile, size, room, owner)] ?: if (owner == null) drawn[CanvasSlot(tile, size)] else null
    }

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
