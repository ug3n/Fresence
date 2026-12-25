package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.addOutline

private const val AROUND = 400f
private const val OVERLAP_PX = 1f

internal class TileEdge(outline: Outline, tile: Size, seatX: Float, unit: Float, deep: Float = 0f) {
    private val bounds = Rect(-seatX / unit, 0f, (tile.width - seatX) / unit, tile.height / unit)
    private val open = Path().apply {
        val sky = Path().apply { addRect(Rect(-AROUND, -AROUND, AROUND, 0f)) }
        val corners = Path().apply { addRect(Rect(bounds.left, 0f, bounds.right, bounds.center.y)) }
        op(sky, corners, PathOperation.Union)
        op(this, covered(outline, seatX, unit, deep), PathOperation.Difference)
    }

    fun behind(x: Float = 0f, tilt: Float = 0f): Path = Path().apply {
        addPath(open)
        if (tilt != 0f) transform(turnAround(bounds.center, tilt))
        translate(Offset(-x, 0f))
    }

    private fun covered(outline: Outline, seatX: Float, unit: Float, deep: Float) = Path().apply {
        addOutline(outline)
        translate(Offset(-seatX, OVERLAP_PX + deep * unit))
        transform(Matrix().apply { scale(1f / unit, 1f / unit) })
    }

    private fun turnAround(center: Offset, degrees: Float) = Matrix().apply {
        translate(center.x, center.y)
        rotateZ(degrees)
        translate(-center.x, -center.y)
    }
}
