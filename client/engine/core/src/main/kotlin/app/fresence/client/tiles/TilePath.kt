package app.fresence.client.tiles

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val CURVE_STEPS = 10
private const val FULL_TURN = 2 * PI.toFloat()

private val pathToken = Regex("""[A-Za-z]|[-+]?(\d+\.?\d*|\.\d+)([eE][-+]?\d+)?""")

private fun arity(command: Char): Int = when (command.uppercaseChar()) {
    'H', 'V' -> 1
    'M', 'L', 'T' -> 2
    'S', 'Q' -> 4
    'C' -> 6
    'A' -> 7
    else -> 0
}

/** The bounds of filled SVG path data and whether a point is painted, by the non-zero rule it is drawn with. */
internal fun pathOutline(data: String): Outline? {
    val tokens = pathToken.findAll(data).map { it.value }.toList()
    val pen = Pen()
    var command = 'M'
    var index = 0
    while (index < tokens.size) {
        if (tokens[index][0].isLetter()) command = tokens[index++][0]
        val count = arity(command)
        if (count == 0) {
            pen.close()
            continue
        }
        if (index + count > tokens.size) break
        pen.draw(command, tokens.subList(index, index + count).map { it.toFloatOrNull() ?: return null })
        if (command == 'M') command = 'L'
        if (command == 'm') command = 'l'
        index += count
    }
    val loops = pen.drawn()
    if (loops.isEmpty()) return null
    val all = loops.flatten()
    val box = Box(all.minOf { it.x }, all.minOf { it.y }, all.maxOf { it.x }, all.maxOf { it.y })
    return box to { x, y -> loops.sumOf { it.winding(x, y) } != 0 }
}

private class Point(val x: Float, val y: Float) {
    fun mirrored(by: Point) = Point(2 * by.x - x, 2 * by.y - y)
}

private fun List<Point>.winding(x: Float, y: Float): Int = indices.sumOf { i ->
    val a = this[i]
    val b = this[(i + 1) % size]
    val side = (b.x - a.x) * (y - a.y) - (x - a.x) * (b.y - a.y)
    when {
        a.y <= y && b.y > y && side > 0 -> 1
        a.y > y && b.y <= y && side < 0 -> -1
        else -> 0
    }
}

private class Pen {
    private val loops = mutableListOf<MutableList<Point>>()
    private var at = Point(0f, 0f)
    private var control: Point? = null
    private var last = 'M'

    fun drawn(): List<List<Point>> = loops.filter { it.size > 1 }

    fun close() {
        at = loops.lastOrNull()?.firstOrNull() ?: at
        loops += mutableListOf(at)
        last = 'Z'
    }

    fun draw(command: Char, values: List<Float>) {
        val base = if (command.isLowerCase()) at else Point(0f, 0f)
        val kind = command.uppercaseChar()
        fun point(i: Int) = Point(base.x + values[i], base.y + values[i + 1])
        when (kind) {
            'M' -> {
                at = point(0)
                loops += mutableListOf(at)
            }

            'H' -> to(Point(base.x + values[0], at.y))

            'V' -> to(Point(at.x, base.y + values[0]))

            'L' -> to(point(0))

            'C' -> curve(point(0), point(2), point(4))

            'S' -> curve(mirrored("CS"), point(0), point(2))

            'Q' -> curve(point(0), point(2))

            'T' -> curve(mirrored("QT"), point(0))

            'A' -> arc(values, point(5))
        }
        last = kind
    }

    private fun mirrored(after: String) = control?.takeIf { last in after }?.mirrored(at) ?: at

    private fun to(next: Point) {
        if (loops.isEmpty()) loops += mutableListOf(at)
        loops.last() += next
        at = next
    }

    private fun curve(vararg points: Point) {
        val all = listOf(at, *points)
        control = points[points.size - 2]
        for (step in 1..CURVE_STEPS) {
            val t = step / CURVE_STEPS.toFloat()
            var row = all
            while (row.size > 1) row = row.zipWithNext { a, b -> Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t) }
            to(row.single())
        }
    }

    /** By the centre of the ellipse, as in appendix B.2.4 of SVG 2. */
    private fun arc(values: List<Float>, end: Point) {
        val turn = values[2] * PI.toFloat() / 180
        val cos = cos(turn)
        val sin = sin(turn)
        val halfX = (at.x - end.x) / 2
        val halfY = (at.y - end.y) / 2
        val x = cos * halfX + sin * halfY
        val y = cos * halfY - sin * halfX
        if (values[0] == 0f || values[1] == 0f || (x == 0f && y == 0f)) return to(end)
        val grow = maxOf(1f, hypot(x / values[0], y / values[1]))
        val rx = abs(values[0]) * grow
        val ry = abs(values[1]) * grow
        val flat = rx * rx * y * y + ry * ry * x * x
        val far = sqrt(maxOf(0f, (rx * rx * ry * ry - flat) / flat)) * if (values[3] == values[4]) -1 else 1
        val cx = far * rx * y / ry
        val cy = -far * ry * x / rx
        val from = angle((x - cx) / rx, (y - cy) / ry)
        val swept = angle((-x - cx) / rx, (-y - cy) / ry) - from
        val sweep = if (values[4] == 0f) (if (swept > 0) swept - FULL_TURN else swept) else (if (swept < 0) swept + FULL_TURN else swept)
        val middle = Point(cos * cx - sin * cy + (at.x + end.x) / 2, sin * cx + cos * cy + (at.y + end.y) / 2)
        for (step in 1..CURVE_STEPS * 2) {
            val a = from + sweep * step / (CURVE_STEPS * 2)
            to(Point(middle.x + cos * rx * cos(a) - sin * ry * sin(a), middle.y + sin * rx * cos(a) + cos * ry * sin(a)))
        }
    }

    private fun angle(x: Float, y: Float): Float {
        val turn = acos((x / hypot(x, y)).coerceIn(-1f, 1f))
        return if (y < 0) -turn else turn
    }
}
