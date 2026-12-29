package app.fresence.card.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import app.fresence.model.STICKER_GRID
import fresence.content.v1.StickerText
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

private const val LINE_HEIGHT_PER_EM = 1.25f
private const val SAFE_ROWS = 200
private const val FIT_MIN = 0.4f
private const val FIT_STEP = 0.025f
const val FIT_SHRINK = 0.8f
private const val FIT_SLACK = 1e-4f
private const val FIT_SAMPLE = 0.02f
private const val INK_ASCENT = 0.76f
private const val INK_BASE = 0.03f
private const val INK_DESCENT = 0.24f
private const val DESCENDERS = "gjpqyQ,;()[]{}|/@_руфдщцДЦЩ"
private const val FIT_MOVE = 0.005f
private const val FIT_MOVES = 24
private const val FIT_EDGE = 0.015f

// Below WORDS_EDGE, so words the editor laid are not moved again by another screen's text measuring.
private const val LAID_EDGE = 0.005f
private const val LAID_SHRINK = 0.5f
private const val HELD_SLACK = 0.002f
private const val SHRINK_STEPS = 7
private const val WRAP_LINES = 3
private const val WRAP_MOVES = 80
private const val WRAP_GAIN = 1.15f
private const val POUR_STEP = 0.9f
private const val POUR_TRIES = 30
private const val SQUARE_STEP = 0.02f

class MarkPen(internal val measurer: TextMeasurer, internal val font: FontFamily)

@Composable
fun rememberMarkPen(): MarkPen {
    val measurer = rememberTextMeasurer()
    val font = stickerFont()
    return remember(measurer, font) { MarkPen(measurer, font) }
}

fun Offset.turned(degrees: Float): Offset {
    val turn = degrees * PI / 180.0
    val cos = cos(turn).toFloat()
    val sin = sin(turn).toFloat()
    return Offset(x * cos - y * sin, x * sin + y * cos)
}

class MarkFrame(val center: Offset, val size: Size, val tilt: Float) {
    fun local(at: Offset): Offset = (at - center).turned(-tilt)

    fun contains(at: Offset, reach: Float): Boolean = local(at).let { abs(it.x) <= size.width / 2 + reach && abs(it.y) <= size.height / 2 + reach }
}

class PlacedWords(internal val layout: TextLayoutResult, val topLeft: Offset, val tilt: Float, val scale: Float) {
    val lines: Int get() = layout.lineCount
    val frame: MarkFrame
        get() {
            val size = Size(layout.size.width.toFloat(), layout.size.height.toFloat())
            return MarkFrame(topLeft + Offset(size.width / 2, size.height / 2).turned(tilt), size, tilt)
        }
}

val StickerText.laidByWriter: Boolean get() = '\n' in text

class FitLine(val topLeft: Offset, val scale: Float)

private class SafeRows(val left: FloatArray, val right: FloatArray)

private fun safeRows(rim: List<Offset>): SafeRows {
    val left = FloatArray(SAFE_ROWS + 1) { Float.NEGATIVE_INFINITY }
    val right = FloatArray(SAFE_ROWS + 1) { Float.POSITIVE_INFINITY }
    val crossedLeft = IntArray(SAFE_ROWS + 1)
    var a = rim.last()
    for (b in rim) {
        for (i in rowsBetween(a.y, b.y)) {
            val y = i / SAFE_ROWS.toFloat()
            if ((a.y <= y) == (b.y <= y)) continue
            val x = a.x + (y - a.y) / (b.y - a.y) * (b.x - a.x)
            if (x < 0.5f) {
                crossedLeft[i]++
                left[i] = maxOf(left[i], x)
            } else {
                right[i] = minOf(right[i], x)
            }
        }
        a = b
    }
    for (i in 0..SAFE_ROWS) {
        if (crossedLeft[i] % 2 == 1 && right[i].isFinite()) continue
        left[i] = 1f
        right[i] = 0f
    }
    return SafeRows(left, right)
}

private fun rowsBetween(from: Float, to: Float): IntRange =
    maxOf(0, floor(minOf(from, to) * SAFE_ROWS).toInt())..minOf(SAFE_ROWS, ceil(maxOf(from, to) * SAFE_ROWS).toInt())

// At level k, entry i is the pick of the 2^k rows from row i.
private fun rowRuns(rows: FloatArray, pick: (Float, Float) -> Float): List<FloatArray> = generateSequence(1) { it * 2 }
    .takeWhile { it * 2 <= rows.size }
    .runningFold(rows) { runs, half -> FloatArray(runs.size - half) { pick(runs[it], runs[it + half]) } }
    .toList()

private fun endsFirst(ink: List<Rect>): List<Offset> {
    val ends = mutableListOf<Offset>()
    val between = mutableListOf<Offset>()
    ink.forEach { box ->
        val across = ceil(box.width / FIT_SAMPLE).toInt().coerceAtLeast(1)
        val down = ceil(box.height / FIT_SAMPLE).toInt().coerceAtLeast(1)
        for (i in 0..across) {
            val x = box.left + box.width * i / across
            val into = if (i == 0 || i == across) ends else between
            into += Offset(x, box.top)
            into += Offset(x, box.bottom)
        }
        for (i in 1 until down) {
            val y = box.top + box.height * i / down
            between += Offset(box.left, y)
            between += Offset(box.right, y)
        }
    }
    return ends + between
}

class StickerSafe private constructor(rows: SafeRows) {
    private val left = rows.left
    private val right = rows.right
    private val leftRuns = rowRuns(left) { a, b -> maxOf(a, b) }
    private val rightRuns = rowRuns(right) { a, b -> minOf(a, b) }
    private val leftmost = maxOf(0f, left.min())
    private val rightmost = minOf(1f, right.max())

    internal var pointsTried = 0L
        private set

    constructor(rim: List<Offset>) : this(safeRows(rim))

    infix fun within(other: StickerSafe): StickerSafe = StickerSafe(
        SafeRows(FloatArray(SAFE_ROWS + 1) { maxOf(left[it], other.left[it]) }, FloatArray(SAFE_ROWS + 1) { minOf(right[it], other.right[it]) }),
    )

    fun nearest(at: Offset, ink: List<Rect>, tilt: Float, margin: Float, scale: Float = 1f): Offset? = nearestOutline(at, endsFirst(ink), tilt, margin, scale)

    private fun nearestOutline(at: Offset, outline: List<Offset>, tilt: Float, margin: Float, scale: Float): Offset? {
        if (widerThanEveryRow(outline, tilt, margin - HELD_SLACK, scale)) return null
        if (placer(at, outline, tilt, margin - HELD_SLACK)(at.y, scale)?.topLeft == at) return at
        val place = placer(at, outline, tilt, margin)
        var best: Offset? = null
        var far = Float.POSITIVE_INFINITY
        var step = 0
        while (step <= 2 * SAFE_ROWS && step * FIT_MOVE < far) {
            for (sign in intArrayOf(-1, 1)) {
                val found = place(at.y + sign * step * FIT_MOVE, scale)?.topLeft ?: continue
                val distance = (found - at).getDistance()
                if (distance < far) {
                    best = found
                    far = distance
                }
            }
            step++
        }
        return best
    }

    fun confine(at: Offset, ink: List<Rect>, tilt: Float, margin: Float, smallest: Float): FitLine {
        val outline = endsFirst(ink)
        nearestOutline(at, outline, tilt, margin, 1f)?.let { return FitLine(it, 1f) }
        var best = FitLine(Offset(0.5f, 0.5f), smallest)
        var low = smallest
        var high = 1f
        repeat(SHRINK_STEPS) {
            val scale = (low + high) / 2
            val found = nearestOutline(at, outline, tilt, margin, scale)
            if (found == null) {
                high = scale
            } else {
                best = FitLine(found, scale)
                low = scale
            }
        }
        return best
    }

    fun span(top: Float, bottom: Float): Pair<Float, Float> = walls(top, bottom) { l, r -> l to r }

    private inline fun <T> walls(top: Float, bottom: Float, use: (left: Float, right: Float) -> T): T {
        if (top < 0f || bottom > 1f) return use(1f, 0f)
        val from = floor(top * SAFE_ROWS).toInt()
        val to = ceil(bottom * SAFE_ROWS).toInt()
        val level = Int.SIZE_BITS - 1 - (to - from + 1).countLeadingZeroBits()
        val last = to - (1 shl level) + 1
        return use(
            maxOf(0f, leftRuns[level][from], leftRuns[level][last]),
            minOf(1f, rightRuns[level][from], rightRuns[level][last]),
        )
    }

    fun square(): Float = generateSequence(1f) { it - SQUARE_STEP }.takeWhile { it > SQUARE_STEP }.firstOrNull { side ->
        val (l, r) = span(0.5f - side / 2, 0.5f + side / 2)
        l <= 0.5f - side / 2 && r >= 0.5f + side / 2
    } ?: SQUARE_STEP

    fun fit(at: Offset, ink: List<Rect>, tilt: Float, margin: Float): FitLine =
        inPlace(at, ink, tilt, margin) ?: moved(at, ink, tilt, margin, FIT_SHRINK, FIT_MOVES) ?: centred(ink)

    fun inPlace(at: Offset, ink: List<Rect>, tilt: Float, margin: Float): FitLine? {
        val place = placer(at, endsFirst(ink), tilt, margin)
        return scales(1f).filter { it >= FIT_SHRINK - FIT_SLACK }.firstNotNullOfOrNull { place(at.y, it) }
    }

    fun moved(at: Offset, ink: List<Rect>, tilt: Float, margin: Float, from: Float, moves: Int): FitLine? {
        val place = placer(at, endsFirst(ink), tilt, margin)
        val widest = (0..SAFE_ROWS).maxOf { right[it] - left[it] } - 2f * margin
        val wide = ink.maxOf { it.right } - ink.minOf { it.left }
        scales(minOf(from, widest / wide)).forEach { scale ->
            for (step in 0..moves) {
                for (sign in if (step == 0) intArrayOf(1) else intArrayOf(-1, 1)) {
                    place(at.y + sign * step * FIT_MOVE, scale)?.let { return it }
                }
            }
        }
        return null
    }

    fun centred(ink: List<Rect>): FitLine {
        val bounds = Rect(ink.minOf { it.left }, ink.minOf { it.top }, ink.maxOf { it.right }, ink.maxOf { it.bottom })
        return FitLine(Offset(0.5f, 0.5f) - bounds.center * FIT_MIN, FIT_MIN)
    }

    private fun scales(from: Float): List<Float> {
        val top = FIT_MIN + floor((from - FIT_MIN + FIT_SLACK) / FIT_STEP) * FIT_STEP
        return generateSequence(top) { it - FIT_STEP }.takeWhile { it >= FIT_MIN - FIT_SLACK }.toList()
    }

    // No height has walls outside leftmost..rightmost, so placer finds nothing for such an outline.
    private fun widerThanEveryRow(outline: List<Offset>, tilt: Float, margin: Float, scale: Float): Boolean {
        val turn = tilt * PI / 180.0
        val cos = cos(turn).toFloat()
        val sin = sin(turn).toFloat()
        var first = Float.POSITIVE_INFINITY
        var last = Float.NEGATIVE_INFINITY
        for (point in outline) {
            val dx = point.x * scale
            val dy = point.y * scale
            val px = dx * cos - dy * sin
            first = minOf(first, px)
            last = maxOf(last, px)
        }
        return leftmost + margin - first > rightmost - margin - last
    }

    private fun placer(at: Offset, outline: List<Offset>, tilt: Float, margin: Float): (Float, Float) -> FitLine? {
        val turn = tilt * PI / 180.0
        val cos = cos(turn).toFloat()
        val sin = sin(turn).toFloat()
        return place@{ y, scale ->
            var lo = Float.NEGATIVE_INFINITY
            var hi = Float.POSITIVE_INFINITY
            for (point in outline) {
                pointsTried++
                val dx = point.x * scale
                val dy = point.y * scale
                val px = dx * cos - dy * sin
                val py = y + dx * sin + dy * cos
                walls(py - margin, py + margin) { l, r ->
                    lo = maxOf(lo, l + margin - px)
                    hi = minOf(hi, r - margin - px)
                }
                if (lo > hi) return@place null
            }
            FitLine(Offset(at.x.coerceIn(lo, hi), y), scale)
        }
    }
}

fun Density.placeWords(text: StickerText, square: Rect, pen: MarkPen, safe: StickerSafe?): PlacedWords? {
    val measurer = pen.measurer
    val unit = square.width / STICKER_GRID
    val at = square.topLeft + Offset(text.x * unit, text.y * unit)
    val size = wordsPx(text.size, unit)
    val tilt = text.tilt.toFloat()
    fun style(px: Float) = TextStyle(fontFamily = pen.font, fontWeight = FontWeight.Bold, fontSize = px.toSp())
    if (text.laidByWriter) return laid(text, at, square, safe, pen, ::style)
    fun line(px: Float) = measurer.measure(text.text, style(px), softWrap = false, maxLines = 1, density = this)
    val full = line(size)
    if (safe == null) return PlacedWords(full, at, tilt, 1f)
    val canvas = stickerCanvas(square)
    val side = canvas.width
    val typed = (at - canvas.topLeft) / side
    val margin = StickerGap.toPx() / side + FIT_EDGE
    fun ink(layout: TextLayoutResult) = inkBoxes(layout, size, side)
    val one = ink(full)
    if (one.isEmpty()) return null
    val kept = safe.inPlace(typed, one, tilt, margin)
    val (lines, fit) = kept?.let { text.text to it } ?: wrapped(text.text, full, size, measurer, ::style, ::ink, safe, typed, tilt, margin)
        ?: return poured(text.text, size, canvas, safe, tilt, measurer, ::style)
    val layout = when {
        lines != text.text -> block(lines, size * fit.scale, measurer, ::style)
        fit.scale < 1f -> line(size * fit.scale)
        else -> full
    }
    val topLeft = if (fit.scale == 1f && fit.topLeft == typed) at else canvas.topLeft + fit.topLeft * side
    return PlacedWords(layout, topLeft, tilt, fit.scale)
}

private fun Density.laid(text: StickerText, at: Offset, square: Rect, safe: StickerSafe?, pen: MarkPen, style: (Float) -> TextStyle): PlacedWords {
    val measurer = pen.measurer
    val lines = text.text.trimEnd('\n')
    val px = wordsPx(text.size, square.width / STICKER_GRID)
    val tilt = text.tilt.toFloat()
    val wired = PlacedWords(block(lines, px, measurer, style), at, tilt, 1f)
    if (safe == null) return wired
    val canvas = stickerCanvas(square)
    val typed = wired.centreOn(canvas)
    val fit = safe.confine(typed, wired.lineInk(px, canvas.width), tilt, LAID_EDGE, WordsSizes.first * LAID_SHRINK / text.size)
    if (fit.scale == 1f && fit.topLeft == typed) return wired
    val layout = if (fit.scale == 1f) wired.layout else block(lines, px * fit.scale, measurer, style)
    val half = Offset(layout.size.width / 2f, layout.size.height / 2f)
    return PlacedWords(layout, canvas.topLeft + fit.topLeft * canvas.width - half.turned(tilt), tilt, fit.scale)
}

internal fun wordsPx(size: Int, unit: Float): Float = size * unit * STICKER_TEXT_SCALE / LINE_HEIGHT_PER_EM

internal fun PlacedWords.centreOn(canvas: Rect): Offset = (frame.center - canvas.topLeft) / canvas.width

internal fun PlacedWords.lineInk(px: Float, side: Float): List<Rect> {
    val middle = Offset(layout.size.width / 2f, layout.size.height / 2f) / side
    return inkBoxes(layout, px, side).groupBy { it.top }.values.map { line ->
        Rect(line.minOf { it.left }, line.first().top, line.maxOf { it.right }, line.maxOf { it.bottom }).translate(-middle)
    }
}

private fun inkBoxes(layout: TextLayoutResult, size: Float, side: Float): List<Rect> {
    val chars = layout.layoutInput.text.text
    return chars.indices.filterNot { chars[it].isWhitespace() }.map { i ->
        val box = layout.getBoundingBox(i)
        val baseline = layout.getLineBaseline(layout.getLineForOffset(i))
        val below = if (chars[i] in DESCENDERS || chars[i].isSurrogate()) INK_DESCENT else INK_BASE
        Rect(box.left / side, (baseline - INK_ASCENT * size) / side, box.right / side, (baseline + below * size) / side)
    }
}

internal fun DrawScope.drawWords(text: StickerText, color: Color, square: Rect, pen: MarkPen, safe: StickerSafe?, share: Float = 1f) {
    if (share <= 0f) return
    val placed = placeWords(text, square, pen, safe) ?: return
    rotate(placed.tilt, placed.topLeft) { if (share >= 1f) drawText(placed.layout, color, placed.topLeft) else drawWritten(placed, color, share) }
}

private fun Density.wrapped(
    text: String,
    full: TextLayoutResult,
    size: Float,
    measurer: TextMeasurer,
    style: (Float) -> TextStyle,
    ink: (TextLayoutResult) -> List<Rect>,
    safe: StickerSafe,
    typed: Offset,
    tilt: Float,
    margin: Float,
): Pair<String, FitLine>? {
    val single = safe.moved(typed, ink(full), tilt, margin, FIT_SHRINK, FIT_MOVES)?.let { text to it }
    return (2..WRAP_LINES).fold(single) { best, count ->
        val lines = splitLines(text, count, full) ?: return@fold best
        val fit = safe.moved(typed, ink(block(lines, size, measurer, style)), tilt, margin, 1f, WRAP_MOVES) ?: return@fold best
        if (best == null || fit.scale >= best.second.scale * WRAP_GAIN) lines to fit else best
    }
}

private fun Density.poured(
    text: String,
    size: Float,
    canvas: Rect,
    safe: StickerSafe,
    tilt: Float,
    measurer: TextMeasurer,
    style: (Float) -> TextStyle,
): PlacedWords {
    val turn = tilt * PI.toFloat() / 180f
    val room = (safe.square() * canvas.width / (abs(cos(turn)) + abs(sin(turn)))).toInt().coerceAtLeast(1)
    val tries = generateSequence(FIT_MIN) { it * POUR_STEP }.take(POUR_TRIES).map { scale ->
        val centred = style(size * scale).copy(textAlign = TextAlign.Center)
        scale to measurer.measure(text, centred, constraints = Constraints.fixedWidth(room), density = this)
    }
    val (scale, layout) = tries.firstOrNull { it.second.size.height <= room } ?: tries.last()
    val half = Offset(layout.size.width / 2f, layout.size.height / 2f)
    return PlacedWords(layout, canvas.center - half.turned(tilt), tilt, scale)
}

private fun Density.block(lines: String, px: Float, measurer: TextMeasurer, style: (Float) -> TextStyle): TextLayoutResult {
    val left = measurer.measure(lines, style(px), softWrap = false, density = this)
    val centred = style(px).copy(textAlign = TextAlign.Center)
    return measurer.measure(lines, centred, softWrap = false, constraints = Constraints.fixedWidth(left.size.width), density = this)
}

fun splitLines(text: String, count: Int, layout: TextLayoutResult): String? {
    val words = Regex("\\S+").findAll(text).map { it.range }.toList()
    if (words.size < count) return null
    fun wide(from: Int, to: Int) = layout.getBoundingBox(words[to].last).right - layout.getBoundingBox(words[from].first).left
    fun cuts(from: Int, left: Int): Pair<Float, List<Int>> {
        if (left == 1) return wide(from, words.lastIndex) to emptyList()
        return (from + 1..words.size - left + 1).map { cut ->
            val (rest, more) = cuts(cut, left - 1)
            maxOf(wide(from, cut - 1), rest) to listOf(cut) + more
        }.minBy { it.first }
    }
    val starts = listOf(0) + cuts(0, count).second
    return starts.indices.joinToString("\n") { i ->
        val end = if (i == starts.lastIndex) words.lastIndex else starts[i + 1] - 1
        text.substring(words[starts[i]].first, words[end].last + 1)
    }
}
