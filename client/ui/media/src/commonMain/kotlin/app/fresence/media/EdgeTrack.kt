package app.fresence.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

private const val OUTLINE_SAMPLES = 256
private const val INSET_STEP_PX = 2f
private const val INSET_ARC_STEP = 0.2f
private const val INSET_MIN_MITER = 0.25f
private const val LEVEL_SAMPLES = 24
private const val LEVEL_FADE = 2f

class EdgeTrack(outline: Outline, inset: Float) {
    private val vertices = outline.toPath().insetBy(inset)
    val path: Path = vertices.closedPath()
    private val measure = PathMeasure().apply { setPath(path, true) }
    val length = measure.length
    private val reach = vertices.indices.runningFold(0f) { travelled, it -> travelled + (vertices[(it + 1) % vertices.size] - vertices[it]).getDistance() }
    private val samples = (0 until OUTLINE_SAMPLES).map { measure.getPosition(length * it / OUTLINE_SAMPLES) }
    private val center = path.getBounds().center
    private val start = sampleOnAxis(above = true) * length / OUTLINE_SAMPLES
    private val clockwise = samples.isClockwise()

    val bottom: Float = fractionNear(samples[sampleOnAxis(above = false)])

    private fun sampleOnAxis(above: Boolean): Int = samples.indices
        .filter { if (above) samples[it].y < center.y else samples[it].y > center.y }
        .minBy { abs(samples[it].x - center.x) }

    private fun distanceAt(fraction: Float): Float {
        val travelled = length * fraction
        return ((if (clockwise) start + travelled else start - travelled) % length + length) % length
    }

    fun pointAt(fraction: Float): Offset = measure.getPosition(distanceAt(fraction))

    fun fractionNear(point: Offset): Float {
        val nearest = samples.indices.minBy { (samples[it] - point).getDistanceSquared() } * length / OUTLINE_SAMPLES
        val along = if (clockwise) nearest - start else start - nearest
        return (along % length + length) % length / length
    }

    // Tile shapes are star-shaped around their center, so the edge sample in the point's direction decides.
    fun encloses(point: Offset): Boolean {
        val reach = point - center
        return reach.getDistance() <= (toward(reach) - center).getDistance()
    }

    fun toward(direction: Offset): Offset {
        val angle = atan2(direction.y, direction.x)
        return samples.minBy { angleBetween(atan2(it.y - center.y, it.x - center.x), angle) }
    }

    fun travelled(fraction: Float, into: Path) {
        into.rewind()
        val travelled = length * fraction
        stretch(if (clockwise) start else start - travelled, travelled, into)
    }

    companion object {
        fun inside(outline: Outline, size: Size, inset: Float): EdgeTrack? =
            if (size.width > 2 * inset && size.height > 2 * inset) EdgeTrack(outline, inset) else null
    }

    private var levelReach = -1f
    private var levelFlat = 0f

    // The row sits on the lowest point of the track within reach of the bottom, fading back to the track over the next stretch of the same length.
    fun levelAt(fraction: Float, reach: Float): Offset {
        val own = pointAt(wrap(fraction))
        val offset = abs((((fraction - bottom) % 1f + 1.5f) % 1f - 0.5f) * length)
        val weight = ((reach * LEVEL_FADE - offset) / (reach * (LEVEL_FADE - 1f))).coerceIn(0f, 1f)
        if (weight == 0f) return own
        return Offset(own.x, own.y + (flatWithin(reach) - own.y).coerceAtLeast(0f) * weight)
    }

    private fun flatWithin(reach: Float): Float {
        if (reach != levelReach) {
            levelFlat = (0..LEVEL_SAMPLES).maxOf { pointAt(wrap(bottom + (it / LEVEL_SAMPLES.toFloat() * 2f - 1f) * reach / length)).y }
            levelReach = reach
        }
        return levelFlat
    }

    private fun wrap(fraction: Float): Float = (fraction % 1f + 1f) % 1f

    fun around(fraction: Float, span: Float, into: Path) {
        into.rewind()
        stretch(distanceAt(fraction) - span / 2, span, into)
    }

    // Walks the vertices instead of PathMeasure.getSegment: on Android a segment that ends at the seam comes back empty.
    private fun stretch(begin: Float, span: Float, into: Path) {
        if (!(span > 0f) || !(length > 0f) || vertices.isEmpty()) return
        val from = (begin % length + length) % length
        val start = measure.getPosition(from)
        into.moveTo(start.x, start.y)
        val scale = reach.last() / length
        var lap = 0f
        var next = reach.indexOfFirst { it > from * scale }.coerceAtLeast(0)
        while (true) {
            if (next >= vertices.size) {
                next = 0
                lap += length
            }
            val at = reach[next] / scale + lap
            if (!(at < from + span) || lap > span + length) break
            into.lineTo(vertices[next].x, vertices[next].y)
            next++
        }
        val end = measure.getPosition((from + span) % length)
        into.lineTo(end.x, end.y)
    }
}

fun Outline.insetByNormals(inset: Float): Outline = Outline.Generic(toPath().insetBy(inset).closedPath())

private fun List<Offset>.closedPath(): Path = Path().apply {
    forEachIndexed { i, point -> if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) }
    close()
}

private fun Outline.toPath(): Path = Path().also {
    when (this) {
        is Outline.Generic -> it.addPath(path)
        is Outline.Rounded -> it.addRoundRect(roundRect)
        is Outline.Rectangle -> it.addRect(rect)
    }
}

private fun List<Offset>.isClockwise(): Boolean = indices.sumOf {
    val a = this[it]
    val b = this[(it + 1) % size]
    (a.x * b.y - b.x * a.y).toDouble()
} > 0

private fun Path.insetBy(inset: Float): List<Offset> {
    val measure = PathMeasure().apply { setPath(this@insetBy, true) }
    val steps = maxOf(OUTLINE_SAMPLES, ceil(measure.length / INSET_STEP_PX).toInt())
    val points = (0 until steps).map { measure.getPosition(measure.length * it / steps) }
    val sign = if (points.isClockwise()) 1f else -1f
    val normals = points.indices.map {
        val along = points[(it + 1) % steps] - points[it]
        val reach = along.getDistance()
        if (reach == 0f) Offset.Zero else Offset(-along.y, along.x) * (sign / reach)
    }
    return buildList {
        points.forEachIndexed { i, point ->
            val before = normals[(i + steps - 1) % steps]
            val after = normals[i]
            val dot = before.x * after.x + before.y * after.y
            val cross = before.x * after.y - before.y * after.x
            if (cross * sign < 0f) {
                val turn = atan2(cross, dot)
                val parts = maxOf(1, ceil(abs(turn) / INSET_ARC_STEP).toInt())
                for (part in 0..parts) {
                    val angle = turn * part / parts
                    add(point + Offset(before.x * cos(angle) - before.y * sin(angle), before.x * sin(angle) + before.y * cos(angle)) * inset)
                }
            } else {
                add(point + (before + after) * (inset / (1f + dot).coerceAtLeast(INSET_MIN_MITER)))
            }
        }
    }
}

private fun angleBetween(a: Float, b: Float): Float {
    val turn = abs(a - b) % (2 * PI.toFloat())
    return minOf(turn, 2 * PI.toFloat() - turn)
}
