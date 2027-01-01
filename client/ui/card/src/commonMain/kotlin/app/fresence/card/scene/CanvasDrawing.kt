package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import app.fresence.model.canvas.STEPS_PER_UNIT
import app.fresence.model.canvas.canvasCost
import app.fresence.uikit.attempt
import fresence.content.v1.CanvasCap
import fresence.content.v1.CanvasDrop
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasRibbon
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

private const val COORDINATES_OF_CUBIC = 6
private const val RIBBON_STEP = 0.7f
private const val RIBBON_POINTS_MAX = 24_000
private const val WEIGHT_STEP = 50
private const val WEIGHT_MIN = 100
private const val WEIGHT_MAX = 1000
private val Cyrillic = '\u0400'..'\u04FF'

sealed interface CanvasPicture {
    class Drawn(val image: ImageBitmap) : CanvasPicture

    /** A placeholder stands in for the canvas. */
    class Refused(val reason: String) : CanvasPicture
}

fun interface CanvasReplayer {
    fun replay(drawing: CanvasDrawing, colors: ColorScheme): ImageBitmap
}

internal fun ribbonStepFor(length: Float): Float = max(RIBBON_STEP, length / RIBBON_POINTS_MAX)

/** [scale] is pixels in a unit. [sizeRibbons] is the length of the ribbons of the whole size, which share one budget of points. */
suspend fun CanvasReplayer.picture(canvas: SceneCanvas, outlines: List<Outline>, colors: ColorScheme, scale: Float, sizeRibbons: Float = 0f): CanvasPicture =
    withContext(CanvasDispatchers.replay) {
        val cost = canvasCost(canvas, outlines)
        cost.refusal?.let { return@withContext CanvasPicture.Refused(it) }
        attempt { replay(CanvasDrawing(canvas, outlines, scale, max(cost.ribbons, sizeRibbons)), colors) }
            .fold({ CanvasPicture.Drawn(it) }, { CanvasPicture.Refused("not drawn: ${it::class.simpleName} ${it.message}") })
    }

/** A list inside the bounds of [canvasCost]: only [picture] makes one. For one thread. */
class CanvasDrawing internal constructor(internal val canvas: SceneCanvas, private val outlines: List<Outline>, internal val scale: Float, ribbons: Float) {
    val width: Int = max(1, ceil(canvas.w * scale).toInt())
    val height: Int = max(1, ceil(canvas.h * scale).toInt())

    private val ribbonStep = ribbonStepFor(ribbons)
    private val paths = arrayOfNulls<Path>(outlines.size)

    internal fun path(index: Int): Path = paths[index] ?: outlines[index].whole().also { paths[index] = it }

    internal fun path(index: Int, evenOdd: Boolean): Path =
        if (!evenOdd) path(index) else Path().apply { addPath(path(index)) }.apply { fillType = PathFillType.EvenOdd }

    /** Pixels of a side of a pattern's cell: a cell larger than the canvas is drawn coarser, not larger. */
    internal fun cellSide(side: Float, density: Float): Int = (side * density).coerceIn(1f, max(width, height).toFloat()).roundToInt()

    // One outline, there on the left and back on the right, and a circle wherever the half width bends tighter than itself.
    internal fun ribbon(ribbon: CanvasRibbon): Path {
        val out = Path()
        val round = ribbon.cap != CanvasCap.CANVAS_CAP_BUTT
        for (contour in outlines[ribbon.outline].contours()) {
            val measure = PathMeasure().apply { setPath(contour, false) }
            val length = measure.length
            if (length <= 0f) continue
            val steps = max(2, ceil(length / ribbonStep).toInt())
            val back = ArrayList<Offset>(steps + 1)
            val knots = mutableListOf<Rect>()
            var turnedFrom = 0f
            for (i in 0..steps) {
                val share = i.toFloat() / steps
                val at = measure.getPosition(share * length)
                val way = measure.getTangent(share * length)
                val half = ribbon.widths.at(share) / 2
                val side = Offset(-way.y, way.x) * half
                (at + side).let { if (i == 0) out.moveTo(it.x, it.y) else out.lineTo(it.x, it.y) }
                back += at - side
                val heading = atan2(way.y, way.x)
                val swept = (heading - turnedFrom).toDouble()
                val turn = abs(swept - 2 * PI * round(swept / (2 * PI))).toFloat()
                turnedFrom = heading
                val end = i == 0 || i == steps
                if (half > 0f && (if (end) round else turn * half > length / steps)) knots += Rect(at, half)
            }
            for (point in back.asReversed()) out.lineTo(point.x, point.y)
            out.close()
            for (knot in knots) out.addOval(knot, Path.Direction.CounterClockwise)
        }
        return out
    }
}

private fun List<Float>.at(share: Float): Float {
    if (size == 1) return this[0]
    val position = share * (size - 1)
    val i = position.toInt().coerceAtMost(size - 2)
    return this[i] + (this[i + 1] - this[i]) * (position - i)
}

private fun Outline.whole(): Path = Path().also { path -> trace { path } }

private fun Outline.contours(): List<Path> {
    val out = mutableListOf<Path>()
    trace { verb -> if (verb == 'M') Path().also { out += it } else out.last() }
    return out
}

/** [target] says where a verb goes. After a closed contour the next one starts where that one did, as in SVG. */
private fun Outline.trace(target: (verb: Char) -> Path) {
    val unit = if (per_unit == 0) STEPS_PER_UNIT.toFloat() else per_unit.toUInt().toFloat()
    val to = FloatArray(COORDINATES_OF_CUBIC)
    var (x, y, used) = Triple(0L, 0L, 0)
    var start = Offset.Zero
    var closed = false
    for (verb in verbs) {
        if (closed && verb != 'M') target('M').moveTo(start.x, start.y)
        val points = when (verb) {
            'C' -> 3
            'Q' -> 2
            'Z' -> 0
            else -> 1
        }
        repeat(points) { i ->
            x += steps[used++]
            y += steps[used++]
            to[i * 2] = x / unit
            to[i * 2 + 1] = y / unit
        }
        val path = target(verb)
        when (verb) {
            'M' -> path.moveTo(to[0], to[1]).also { start = Offset(to[0], to[1]) }
            'L' -> path.lineTo(to[0], to[1])
            'Q' -> path.quadraticTo(to[0], to[1], to[2], to[3])
            'C' -> path.cubicTo(to[0], to[1], to[2], to[3], to[4], to[5])
            'Z' -> path.close()
        }
        closed = verb == 'Z'
    }
}

internal const val SIGMAS = 3f
internal const val LEAST_RADIUS = 0.001f
internal const val HIGHEST_FREQUENCY = 1000f

/** The outside of a shape as far as the blur of its inner shade reaches. */
internal fun Path.around(drop: CanvasDrop): Path {
    val shape = this
    val reach = 2 * (SIGMAS * drop.blur / 2 + abs(drop.dx) + abs(drop.dy) + 1)
    return Path().apply {
        addPath(shape)
        addRect(shape.getBounds().inflate(reach))
        fillType = PathFillType.EvenOdd
    }
}

/** Nothing of it has an area. */
internal val CanvasGroup.flat: Boolean get() = scale_x == 0f || scale_y == 0f

/** Places never go back, whatever was sent: Skia and Android differ in what they do with one that does. */
internal fun CanvasGradient.tones(color: (String) -> Int): List<Pair<Float, Int>> {
    var last = 0f
    return stops.map { stop ->
        last = max(last, stop.at.coerceIn(0f, 1f))
        last to color(stop.color)
    }
}

internal val CanvasPattern.zoom: Float get() = scale ?: 1f

/** [file] is a font of the app's resources, or `<pack>@<version>/<name>` of a style pack. */
internal data class CanvasFace(val file: String, val axes: Map<String, Float>) {
    val ofPack: Boolean get() = PackFont.matches(file)
}

private val PackFont = Regex("[a-z0-9_-]+@[0-9]+/[A-Za-z0-9_-]+")

internal val CanvasFiles = mapOf(
    "" to "google_sans",
    "google_sans" to "google_sans",
    "google_sans_flex" to "google_sans_flex",
    "google_sans_code" to "google_sans_code",
    "material_symbols_rounded" to "material_symbols_rounded",
    "mono" to "google_sans_code",
    "icon" to "material_symbols_rounded",
)

internal class Sign(val at: Int, val text: String)

internal fun signsOf(text: String): List<Sign> = buildList {
    var at = 0
    while (at < text.length) {
        val end = at + if (text[at].isHighSurrogate() && text.getOrNull(at + 1)?.isLowSurrogate() == true) 2 else 1
        add(Sign(at, text.substring(at, end)))
        at = end
    }
}

// The canvas recorder's measure() adds the same tracking, one gap less than the code points.
internal fun trackedWidth(natural: Float, spacing: Float, signs: Int): Float = natural + spacing * max(0, signs - 1)

/** Weights go in steps, so that a list cannot ask for a thousand faces. The flexible font has no Cyrillic. */
internal fun canvasFace(name: String, weight: Int, text: String): CanvasFace {
    val flex = FlexFaces[name]
    val file = when {
        flex != null -> "google_sans_flex"
        PackFont.matches(name) -> name
        else -> requireNotNull(CanvasFiles[name]) { "no font $name" }
    }
    val asked = weight.takeIf { it != 0 }?.let { sent ->
        val known = sent.toUInt().coerceAtMost(WEIGHT_MAX.toUInt()).toInt()
        max(WEIGHT_MIN, (known.toFloat() / WEIGHT_STEP).roundToInt() * WEIGHT_STEP)
    }
    val axes = buildMap {
        (asked ?: flex?.weight)?.let { put("wght", min(it, WEIGHT_MAX).toFloat()) }
        if (flex != null) put("wdth", flex.width)
        if (flex != null) put("ROND", flex.round)
    }
    if (file == "google_sans_flex" && text.any { it in Cyrillic }) return CanvasFace("google_sans", axes.filterKeys { it == "wght" })
    return CanvasFace(file, axes)
}
