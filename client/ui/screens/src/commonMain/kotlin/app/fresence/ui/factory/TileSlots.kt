package app.fresence.ui.factory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp

/** Where a drawn tile flies from and to. */
@Stable
internal class TileSlots {
    /** The cells of the made tiles. */
    val bounds = mutableStateMapOf<String, Rect>()

    /** What the cell of the arriving tile shows once it has landed. */
    val looks = mutableStateMapOf<String, @Composable () -> Unit>()

    /** The figure of the ask field, where the tile is born. */
    var figure by mutableStateOf<Rect?>(null)

    /** The tile still on its way: its cell keeps waiting until it lands. */
    var arriving by mutableStateOf<String?>(null)

    var turnedTo: String? = null
}

internal class TileSlot(val slots: TileSlots, val tile: String, val drawn: Boolean)

@Composable
internal fun Modifier.tileSlot(slot: TileSlot?, corner: Dp, look: @Composable () -> Unit): Modifier {
    val slots = slot?.slots ?: return this
    val tile = slot.tile
    DisposableEffect(slots, tile) {
        onDispose {
            slots.bounds.remove(tile)
            slots.looks.remove(tile)
        }
    }
    val arriving = slots.arriving == tile
    SideEffect { if (arriving && slot.drawn) slots.looks[tile] = look }
    val placed = onPlaced { slots.bounds[tile] = it.boundsInRoot() }
    return if (arriving) placed.waitingPlate(corner).drawWithContent {} else placed
}
