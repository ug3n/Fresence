package app.fresence.ui.factory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import app.fresence.model.scene.TileSketch

/** Where the cells of asked and drawn tiles stand, for the wait canvas to fly to. */
@Stable
internal class TileSlots(private val unfold: () -> Unit) {
    val bounds = mutableStateMapOf<String, Rect>()

    /** The tile still being drawn: its cell shows the wait and leads back to the canvas. */
    var drawing by mutableStateOf<String?>(null)

    var sketch by mutableStateOf<TileSketch?>(null)

    /** The tile whose cell the canvas stands in for. */
    var covered by mutableStateOf<String?>(null)

    fun open(tile: String, otherwise: () -> Unit) = if (tile == drawing) unfold() else otherwise()
}

internal class TileSlot(val slots: TileSlots, val tile: String)

@Composable
internal fun Modifier.tileSlot(slot: TileSlot?): Modifier {
    val slots = slot?.slots ?: return this
    val tile = slot.tile
    DisposableEffect(slots, tile) { onDispose { slots.bounds.remove(tile) } }
    return onPlaced { slots.bounds[tile] = it.boundsInRoot() }.graphicsLayer { alpha = if (slots.covered == tile) 0f else 1f }
}
