package app.fresence.card.scene

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.vector.PathParser
import androidx.graphics.shapes.RoundedPolygon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal const val OUTLINE_POINTS = 240
private const val STEPS_PER_CUBIC = 10
private const val MAX_LOBES = 24
private const val OUTLINE_CACHE = 200

private val cache = LinkedHashMap<String, FloatArray>()

/** `name` is a MaterialShapes name, `lobes:<count>:<depth>`, `round:<ratio>:<radius>` or an SVG path in the unit square. */
internal fun outlinePoints(name: String): FloatArray {
    cache[name]?.let { return it }
    val points = build(name)
    if (cache.size >= OUTLINE_CACHE) cache.remove(cache.keys.first())
    cache[name] = points
    return points
}

private fun build(name: String): FloatArray {
    val parts = name.split(':')
    return when {
        name.equals("circle", ignoreCase = true) -> centredCircle()
        parts[0] == "lobes" -> lobed(parts.number(1, 6f).toInt(), parts.number(2, 0.16f))
        parts[0] == "round" -> roundRect(roundBox(parts))
        name.length > 1 && name[0] == 'M' && !name[1].isLetter() -> svgLoop(name) ?: centredCircle()
        else -> material(name)?.loop() ?: centredCircle()
    }
}

private fun List<String>.number(index: Int, default: Float): Float = getOrNull(index)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: default

private const val MIN_ASPECT = 0.01f

private fun centredCircle(): FloatArray = lobed(count = 0, depth = 0f)

private fun lobed(count: Int, depth: Float): FloatArray {
    val dip = if (count < 2) 0f else depth.coerceIn(0f, 0.6f)
    val points = FloatArray(OUTLINE_POINTS * 2)
    for (i in 0 until OUTLINE_POINTS) {
        val turn = 2 * PI.toFloat() * i / OUTLINE_POINTS
        val reach = 0.5f * (1f - dip * (0.5f - 0.5f * cos(turn * count.coerceAtMost(MAX_LOBES))))
        points[i * 2] = sin(turn) * reach
        points[i * 2 + 1] = -cos(turn) * reach
    }
    return points
}

/** An outline the platform draws as a primitive, in fractions of the node's width and height. */
internal class BoxOutline(val width: Float, val height: Float, val radius: Float) {
    val oval: Boolean get() = radius * 2 >= maxOf(width, height)
}

internal fun boxOutline(name: String): BoxOutline? {
    val parts = name.split(':')
    return when {
        name.equals("circle", ignoreCase = true) -> BoxOutline(1f, 1f, 0.5f)
        parts[0] == "round" -> roundBox(parts)
        else -> null
    }
}

private fun roundBox(parts: List<String>): BoxOutline {
    val aspect = parts.number(1, 1f).coerceIn(MIN_ASPECT, 1 / MIN_ASPECT)
    val width = min(aspect, 1f)
    val height = min(1f / aspect, 1f)
    return BoxOutline(width, height, parts.number(2, 0.25f).coerceIn(0f, min(width, height) / 2))
}

private fun roundRect(box: BoxOutline): FloatArray {
    val w = box.width
    val h = box.height
    val path = Path().apply { addRoundRect(RoundRect(0.5f - w / 2, 0.5f - h / 2, 0.5f + w / 2, 0.5f + h / 2, CornerRadius(box.radius))) }
    return measured(path) ?: MaterialShapes.Square.loop()
}

private fun svgLoop(data: String): FloatArray? = try {
    measured(PathParser().parsePathString(data).toPath())
} catch (_: IllegalArgumentException) {
    null
}

private fun measured(path: Path): FloatArray? {
    // Skia flattens a path in the unit square to a handful of segments, so it is measured large.
    val large = Path().apply {
        addPath(path)
        transform(Matrix().apply { scale(MEASURE_SCALE, MEASURE_SCALE) })
    }
    val measure = PathMeasure().apply { setPath(large, true) }
    if (measure.length <= 0f) return null
    val raw = FloatArray(OUTLINE_POINTS * 2)
    for (i in 0 until OUTLINE_POINTS) {
        val at = measure.getPosition(measure.length * i / OUTLINE_POINTS)
        raw[i * 2] = at.x / MEASURE_SCALE - 0.5f
        raw[i * 2 + 1] = at.y / MEASURE_SCALE - 0.5f
    }
    return fromTop(raw)
}

private const val MEASURE_SCALE = 500f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val MaterialOutlines: Map<String, () -> RoundedPolygon> = with(MaterialShapes) {
    mapOf(
        "circle" to { Circle },
        "square" to { Square },
        "slanted" to { Slanted },
        "arch" to { Arch },
        "fan" to { Fan },
        "arrow" to { Arrow },
        "semicircle" to { SemiCircle },
        "oval" to { Oval },
        "pill" to { Pill },
        "triangle" to { Triangle },
        "diamond" to { Diamond },
        "clamshell" to { ClamShell },
        "pentagon" to { Pentagon },
        "gem" to { Gem },
        "sunny" to { Sunny },
        "verysunny" to { VerySunny },
        "cookie4" to { Cookie4Sided },
        "cookie6" to { Cookie6Sided },
        "cookie7" to { Cookie7Sided },
        "cookie9" to { Cookie9Sided },
        "cookie12" to { Cookie12Sided },
        "ghostish" to { Ghostish },
        "clover4" to { Clover4Leaf },
        "clover8" to { Clover8Leaf },
        "burst" to { Burst },
        "softburst" to { SoftBurst },
        "boom" to { Boom },
        "softboom" to { SoftBoom },
        "flower" to { Flower },
        "puffy" to { Puffy },
        "puffydiamond" to { PuffyDiamond },
        "pixelcircle" to { PixelCircle },
        "pixeltriangle" to { PixelTriangle },
        "bun" to { Bun },
        "heart" to { Heart },
    )
}

private fun material(name: String): RoundedPolygon? = MaterialOutlines[name.lowercase()]?.invoke()

private fun RoundedPolygon.loop(): FloatArray {
    val dense = FloatArray(cubics.size * STEPS_PER_CUBIC * 2)
    var o = 0
    for (cubic in cubics) {
        for (step in 0 until STEPS_PER_CUBIC) {
            val t = step / STEPS_PER_CUBIC.toFloat()
            val u = 1 - t
            val a = u * u * u
            val b = 3 * u * u * t
            val c = 3 * u * t * t
            val d = t * t * t
            dense[o++] = a * cubic.anchor0X + b * cubic.control0X + c * cubic.control1X + d * cubic.anchor1X - 0.5f
            dense[o++] = a * cubic.anchor0Y + b * cubic.control0Y + c * cubic.control1Y + d * cubic.anchor1Y - 0.5f
        }
    }
    return fromTop(resample(dense, OUTLINE_POINTS, closed = true))
}

internal fun resample(points: FloatArray, count: Int, closed: Boolean): FloatArray {
    val n = points.size / 2
    if (n == 0) return FloatArray(count * 2)
    if (n == 1) return FloatArray(count * 2) { points[it % 2] }
    val segments = if (closed) n else n - 1
    val lengths = FloatArray(segments + 1)
    for (i in 0 until segments) {
        val j = (i + 1) % n
        lengths[i + 1] = lengths[i] + hypot(points[j * 2] - points[i * 2], points[j * 2 + 1] - points[i * 2 + 1])
    }
    val total = lengths[segments]
    val out = FloatArray(count * 2)
    var at = 0
    for (k in 0 until count) {
        val want = total * k / (if (closed) count else count - 1)
        while (at < segments - 1 && lengths[at + 1] < want) at++
        val span = lengths[at + 1] - lengths[at]
        val t = if (span <= 0f) 0f else ((want - lengths[at]) / span).coerceIn(0f, 1f)
        val j = (at + 1) % n
        out[k * 2] = points[at * 2] + (points[j * 2] - points[at * 2]) * t
        out[k * 2 + 1] = points[at * 2 + 1] + (points[j * 2 + 1] - points[at * 2 + 1]) * t
    }
    return out
}

private fun fromTop(points: FloatArray): FloatArray {
    val n = points.size / 2
    var area = 0f
    var top = 0
    var best = Float.MAX_VALUE
    for (i in 0 until n) {
        val j = (i + 1) % n
        area += points[i * 2] * points[j * 2 + 1] - points[j * 2] * points[i * 2 + 1]
        val off = abs(atan2(points[i * 2], -points[i * 2 + 1])) / PI.toFloat()
        if (off < best) {
            best = off
            top = i
        }
    }
    val step = if (area >= 0f) 1 else -1
    return FloatArray(points.size) { index ->
        val i = ((top + step * (index / 2)) % n + n) % n
        points[i * 2 + index % 2]
    }
}

private const val CURVE_STEPS = 12
private const val FLAT = 1e-4f

internal fun smoothLine(points: FloatArray, count: Int): FloatArray {
    val n = points.size / 2
    if (n < 3) return resample(points, count, closed = false)
    val steps = (0 until n - 1).map { points[it * 2 + 2] - points[it * 2] }
    if (steps.any { it > 0f } && steps.any { it < 0f }) return resample(bentLine(points), count, closed = false)
    val secant = FloatArray(n - 1) { i ->
        val dx = points[i * 2 + 2] - points[i * 2]
        (points[i * 2 + 3] - points[i * 2 + 1]) / if (abs(dx) < FLAT) FLAT else dx
    }
    val slope = FloatArray(n) { i ->
        when {
            i == 0 -> secant[0]
            i == n - 1 -> secant[n - 2]
            secant[i - 1] * secant[i] <= 0f -> 0f
            else -> 2f / (1f / secant[i - 1] + 1f / secant[i])
        }
    }
    val dense = FloatArray(((n - 1) * CURVE_STEPS + 1) * 2)
    var o = 0
    for (i in 0 until n - 1) {
        val x0 = points[i * 2]
        val y0 = points[i * 2 + 1]
        val dx = points[i * 2 + 2] - x0
        val y1 = points[i * 2 + 3]
        for (s in 0 until CURVE_STEPS) {
            val t = s / CURVE_STEPS.toFloat()
            val t2 = t * t
            val t3 = t2 * t
            dense[o++] = x0 + dx * t
            dense[o++] = (2 * t3 - 3 * t2 + 1) * y0 + (t3 - 2 * t2 + t) * dx * slope[i] + (-2 * t3 + 3 * t2) * y1 + (t3 - t2) * dx * slope[i + 1]
        }
    }
    dense[o++] = points[n * 2 - 2]
    dense[o] = points[n * 2 - 1]
    return resample(dense, count, closed = false)
}

/** A line that turns back, a tail or a spiral, which has no one height for an `x`: centripetal Catmull-Rom through its points. */
private fun bentLine(points: FloatArray): FloatArray {
    val kept = points.toList().chunked(2).let { all -> all.filterIndexed { i, p -> i == 0 || hypot(p[0] - all[i - 1][0], p[1] - all[i - 1][1]) > FLAT } }
    val gaps = kept.zipWithNext { a, b -> sqrt(hypot(b[0] - a[0], b[1] - a[1])) }
    fun speed(i: Int, axis: Int): Float {
        fun over(from: Int) = (kept[from + 1][axis] - kept[from][axis]) / gaps[from]
        if (i == 0) return over(0)
        if (i == kept.lastIndex) return over(i - 1)
        return over(i - 1) - (kept[i + 1][axis] - kept[i - 1][axis]) / (gaps[i - 1] + gaps[i]) + over(i)
    }
    val bent = gaps.indices.flatMap { i ->
        (0 until CURVE_STEPS).flatMap { step ->
            val t = step / CURVE_STEPS.toFloat()
            val t2 = t * t
            val t3 = t2 * t
            (0..1).map { axis ->
                (2 * t3 - 3 * t2 + 1) * kept[i][axis] + (t3 - 2 * t2 + t) * gaps[i] * speed(i, axis) +
                    (-2 * t3 + 3 * t2) * kept[i + 1][axis] + (t3 - t2) * gaps[i] * speed(i + 1, axis)
            }
        }
    }
    return (bent + kept.last()).toFloatArray()
}
