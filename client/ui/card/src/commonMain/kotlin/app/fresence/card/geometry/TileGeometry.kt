package app.fresence.card.geometry

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

val TileGap = 8.dp

fun cellSize(width: Dp): Dp = (width - TileGap * (GRID_COLUMNS - 1)) / GRID_COLUMNS

fun span(cells: Int, cell: Dp): Dp = if (cells > 0) cell * cells + TileGap * (cells - 1) else 0.dp

internal fun span(cells: Float, cell: Dp): Dp = ((cell + TileGap) * cells - TileGap).coerceAtLeast(0.dp)

internal fun rowsSpanning(height: Dp, cell: Dp): Int = ((height + TileGap) / (cell + TileGap)).roundToInt().coerceAtLeast(1)

internal fun Modifier.heightOf(height: () -> Dp) = layout { measurable, constraints ->
    val height = height().roundToPx().coerceAtLeast(0)
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, height) { placeable.place(0, 0) }
}

internal class DpRect(val x: Dp, val y: Dp, val width: Dp, val height: Dp)

internal fun Place.rect(cell: Dp) = DpRect((cell + TileGap) * col, (cell + TileGap) * row, span(cols, cell), span(rows, cell))

internal fun Modifier.placedAt(rect: DpRect) = layout { measurable, constraints ->
    val placeable = measurable.measure(Constraints.fixed(rect.width.roundToPx(), rect.height.roundToPx()))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(rect.x.roundToPx(), rect.y.roundToPx()) }
}
