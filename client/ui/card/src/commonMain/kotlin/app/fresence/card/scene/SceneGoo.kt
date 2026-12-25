package app.fresence.card.scene

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.sin
import kotlin.math.sqrt

private const val STEP = 4f
private const val PAD = 2
private const val OUTSIDE = 1e3f
private const val MIN_RADIUS = 0.3f
private const val WAVE_NUMBER = 0.045f

private const val TOP = 0
private const val RIGHT = 1
private const val BOTTOM = 2
private const val LEFT = 3

// Marching squares: which sides of a cell the outline joins, by the corners inside it; the bits are top left, top right, bottom right, bottom left.
private val CELL_TURNS = arrayOf(
    intArrayOf(),
    intArrayOf(BOTTOM, LEFT),
    intArrayOf(RIGHT, BOTTOM),
    intArrayOf(RIGHT, LEFT),
    intArrayOf(TOP, RIGHT),
    intArrayOf(TOP, LEFT, BOTTOM, RIGHT),
    intArrayOf(TOP, BOTTOM),
    intArrayOf(TOP, LEFT),
    intArrayOf(LEFT, TOP),
    intArrayOf(BOTTOM, TOP),
    intArrayOf(LEFT, BOTTOM, RIGHT, TOP),
    intArrayOf(RIGHT, TOP),
    intArrayOf(LEFT, RIGHT),
    intArrayOf(BOTTOM, RIGHT),
    intArrayOf(LEFT, BOTTOM),
    intArrayOf(),
)

private const val HALF_PIXEL = 0.5f
private val Hairline = Stroke(Stroke.HairlineWidth)

// Android rasterizes an antialiased concave path into a mask on the CPU and uploads it, every frame the outline moves.
internal expect val MasksConcavePaths: Boolean

/** The distance from the point to the liquid: `floor` with the circles of `blobs` smoothly joined to it one by one. */
internal fun gooDistance(x: Float, y: Float, blobs: FloatArray, blend: Float, floor: Float): Float {
    var d = floor
    var b = 0
    while (b < blobs.size) {
        val r = blobs[b + 2]
        if (r > MIN_RADIUS) {
            val dx = x - blobs[b]
            val dy = y - blobs[b + 1]
            val square = dx * dx + dy * dy
            val reach = d + blend + r
            if (reach <= 0f || square < reach * reach) {
                val c = sqrt(square) - r
                val h = (0.5f + 0.5f * (d - c) / blend).coerceIn(0f, 1f)
                d += (c - d) * h - blend * h * (1f - h)
            }
        }
        b += 3
    }
    return d
}

internal class Goo {
    private val hard = Paint().apply { isAntiAlias = false }
    private var columns = 0
    private var rows = 0
    private var surface = FloatArray(0)
    private var field = FloatArray(0)
    private var next = IntArray(0)
    private var pointX = FloatArray(0)
    private var pointY = FloatArray(0)
    private var starts = IntArray(0)
    private var startCount = 0
    private var ring = IntArray(0)

    /** `blobs` holds x, y, radius per circle. */
    fun fill(width: Float, height: Float, blobs: FloatArray, blend: Float, floor: Float?, wave: Float, phase: Float) {
        resize((width / STEP).toInt() + 2 * PAD + 2, (height / STEP).toInt() + 2 * PAD + 2)
        if (floor != null) for (column in 0 until columns) surface[column] = floor + wave * sin((column - PAD) * STEP * WAVE_NUMBER + phase)
        for (row in 0 until rows) {
            val y = (row - PAD) * STEP
            for (column in 0 until columns) {
                val index = row * columns + column
                val edge = row == 0 || column == 0 || row == rows - 1 || column == columns - 1
                field[index] =
                    if (edge) OUTSIDE else gooDistance((column - PAD) * STEP, y, blobs, blend, if (floor == null) OUTSIDE else surface[column] - y)
            }
        }
    }

    private fun resize(newColumns: Int, newRows: Int) {
        columns = newColumns
        rows = newRows
        val size = newColumns * newRows
        if (surface.size != columns) surface = FloatArray(columns)
        if (field.size == size) return
        field = FloatArray(size)
        next = IntArray(size * 2)
        pointX = FloatArray(size * 2)
        pointY = FloatArray(size * 2)
        starts = IntArray(size * 2)
        ring = IntArray(size * 2)
    }

    // A hard fill and a hairline over its edge cover what antialiasing covers when the outline is traced half a pixel in.
    // Translucent paint would show the two overlapping.
    fun DrawScope.drawOutline(path: Path, level: Float, unit: Float, color: Color, alpha: Float, hardEdge: Boolean = MasksConcavePaths) {
        if (!hardEdge || color.alpha * alpha < 1f) {
            trace(path, level, unit)
            drawPath(path, color, alpha)
            return
        }
        trace(path, level - HALF_PIXEL / unit, unit)
        hard.color = color
        drawIntoCanvas { it.drawPath(path, hard) }
        drawPath(path, color, style = Hairline)
    }

    fun trace(path: Path, level: Float, unit: Float) {
        path.rewind()
        next.fill(-1)
        startCount = 0
        for (row in 0 until rows - 1) {
            for (column in 0 until columns - 1) cell(row * columns + column, level)
        }
        for (s in 0 until startCount) emit(path, starts[s], unit)
    }

    private fun cell(i: Int, level: Float) {
        val a = if (field[i] < level) 8 else 0
        val b = if (field[i + 1] < level) 4 else 0
        val c = if (field[i + columns + 1] < level) 2 else 0
        val d = if (field[i + columns] < level) 1 else 0
        val turns = CELL_TURNS[a or b or c or d]
        for (at in turns.indices step 2) link(edge(i, turns[at]), edge(i, turns[at + 1]), level)
    }

    private fun edge(i: Int, side: Int): Int = when (side) {
        TOP -> i
        BOTTOM -> i + columns
        LEFT -> columns * rows + i
        else -> columns * rows + i + 1
    }

    private fun link(from: Int, to: Int, level: Float) {
        place(from, level)
        place(to, level)
        next[from] = to
        starts[startCount++] = from
    }

    private fun place(edge: Int, level: Float) {
        val vertical = edge >= columns * rows
        val i = if (vertical) edge - columns * rows else edge
        val j = if (vertical) i + columns else i + 1
        val t = ((level - field[i]) / (field[j] - field[i])).coerceIn(0f, 1f)
        val x = (i % columns - PAD) * STEP
        val y = (i / columns - PAD) * STEP
        pointX[edge] = if (vertical) x else x + STEP * t
        pointY[edge] = if (vertical) y + STEP * t else y
    }

    private fun emit(path: Path, start: Int, unit: Float) {
        var count = 0
        var at = start
        while (next[at] >= 0) {
            ring[count++] = at
            val following = next[at]
            next[at] = -1
            at = following
        }
        if (count < 3) return
        path.moveTo((pointX[ring[count - 1]] + pointX[ring[0]]) / 2 * unit, (pointY[ring[count - 1]] + pointY[ring[0]]) / 2 * unit)
        for (k in 0 until count) {
            val p = ring[k]
            val q = ring[(k + 1) % count]
            path.quadraticTo(pointX[p] * unit, pointY[p] * unit, (pointX[p] + pointX[q]) / 2 * unit, (pointY[p] + pointY[q]) / 2 * unit)
        }
        path.close()
    }
}
