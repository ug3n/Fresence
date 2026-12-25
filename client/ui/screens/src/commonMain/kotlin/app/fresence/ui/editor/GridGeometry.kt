package app.fresence.ui.editor

import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.fitsIn
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import fresence.content.v1.Widget
import kotlin.math.roundToInt

internal val TileEdge.vertical get() = this == TileEdge.LEFT || this == TileEdge.RIGHT

internal fun TileEdge.cell(place: Place): Int = when (this) {
    TileEdge.LEFT -> place.col
    TileEdge.TOP -> place.row
    TileEdge.RIGHT -> place.col + place.cols - 1
    TileEdge.BOTTOM -> place.row + place.rows - 1
}

internal fun targetPlace(place: Place, offset: Offset, step: Float): Place =
    place.copy(col = place.col + (offset.x / step).roundToInt(), row = place.row + (offset.y / step).roundToInt())

internal fun swapPreview(widgets: List<Widget>, index: Int, target: Place, kind: GridKind): List<Widget>? {
    if (widgets.moved(index, target.col, target.row, kind) != null) return null
    return widgets.moveOrSwap(index, target.col, target.row, kind)?.mapIndexed { i, w -> if (i == index) widgets[index] else w }
}

internal fun List<Widget>.newerOut(index: Int, before: List<Widget>, edge: TileEdge, kind: GridKind): Int {
    fun fromWall(i: Int) = -edge.outward * edge.cell(before[i].gridPlace)
    val lane = before[index].gridPlace

    @Suppress("ktlint:standard:max-line-length")
    fun inLane(i: Int) = before[i].gridPlace.let {
        if (edge.vertical) {
            it.row < lane.row + lane.rows && lane.row < it.row + it.rows
        } else {
            it.col <
                lane.col + lane.cols &&
                lane.col < it.col + it.cols
        }
    }
    return indices.count { it != index && !this[it].gridPlace.fitsIn(kind) && inLane(it) && fromWall(it) > fromWall(index) }
}
