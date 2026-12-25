@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.scene

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

val LocalLivingTiles = staticCompositionLocalOf<LivingTiles?> { null }

val LocalTileActs = staticCompositionLocalOf<TileActs?> { null }

@Stable
internal class LivingTile {
    var distance by mutableFloatStateOf(Float.MAX_VALUE)
}

@Stable
class LivingTiles {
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
