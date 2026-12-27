package app.fresence.card.grid

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.rect
import app.fresence.card.tile.VisibleTile
import app.fresence.card.tile.gridPlace

/** Where the tiles of a card's grid stand, for a press on the card that asks which tile it is over. */
class ShownTiles {
    internal var tiles: List<VisibleTile> = emptyList()
    internal var cell: Dp = 0.dp
    internal var grid: LayoutCoordinates? = null

    /** The id of the tile under `point` of the root, null between tiles and where the grid is folded away. */
    fun under(point: Offset, density: Density): String? {
        val grid = grid?.takeIf { it.isAttached && point in it.boundsInRoot() } ?: return null
        val at = point - grid.positionInRoot()
        val x = with(density) { at.x.toDp() }
        val y = with(density) { at.y.toDp() }
        val tile = tiles.firstOrNull { shown ->
            val rect = shown.widget.gridPlace.rect(cell)
            x in rect.x..rect.x + rect.width && y in rect.y..rect.y + rect.height
        }
        return tile?.widget?.id?.takeIf { it.isNotEmpty() }
    }
}

internal fun Modifier.shownBy(shown: ShownTiles?, tiles: List<VisibleTile>, cell: Dp): Modifier =
    if (shown == null) this else this then ShownTilesElement(shown, tiles, cell)

private data class ShownTilesElement(val shown: ShownTiles, val tiles: List<VisibleTile>, val cell: Dp) : ModifierNodeElement<ShownTilesNode>() {
    override fun create() = ShownTilesNode(this)

    override fun update(node: ShownTilesNode) = node.show(this)
}

private class ShownTilesNode(private var element: ShownTilesElement) :
    Modifier.Node(),
    LayoutAwareModifierNode {
    private var grid: LayoutCoordinates? = null

    override fun onAttach() = show(element)

    override fun onPlaced(coordinates: LayoutCoordinates) {
        grid = coordinates
        element.shown.grid = coordinates
    }

    fun show(element: ShownTilesElement) {
        this.element = element
        element.shown.tiles = element.tiles
        element.shown.cell = element.cell
        element.shown.grid = grid
    }
}
