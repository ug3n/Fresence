package app.fresence.card.sticker

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import app.fresence.model.Stroke
import kotlin.math.hypot

private const val LETTER_INK = 60f
private const val DOT_INK = 40f
private const val WORDS_LEAST = 0.25f
private const val WORDS_MOST = 0.6f
private const val MILLIS_PER_INK = 0.8f
private const val SHORTEST_MS = 700
private const val LONGEST_MS = 2_000

class InkReplay(marks: List<StickerMark>, private val standing: Int = 0) {
    private val spans: List<ClosedFloatingPointRange<Float>>
    val millis: Int

    init {
        val inks = marks.map { it.ink() }
        val (words, lines) = (standing..marks.lastIndex).partition { marks[it] is StickerMark.Words }
        val wordInk = words.sumOf { inks[it].toDouble() }.toFloat()
        val lineInk = lines.sumOf { inks[it].toDouble() }.toFloat()
        val wordShare = when {
            wordInk == 0f -> 0f
            lineInk == 0f -> 1f
            else -> (wordInk / (wordInk + lineInk)).coerceIn(WORDS_LEAST, WORDS_MOST)
        }
        val placed = Array(marks.size) { 0f..0f }
        var at = 0f
        (words + lines).forEach { i ->
            val length = if (i in words) wordShare * inks[i] / wordInk.coerceAtLeast(1f) else (1f - wordShare) * inks[i] / lineInk.coerceAtLeast(1f)
            placed[i] = at..at + length
            at += length
        }
        spans = placed.toList()
        millis = ((wordInk + lineInk) * MILLIS_PER_INK).toInt().coerceIn(SHORTEST_MS, LONGEST_MS)
    }

    internal fun share(mark: Int, drawn: Float): Float {
        val span = spans[mark]
        if (mark < standing || drawn >= 1f || drawn >= span.endInclusive) return 1f
        return ((drawn - span.start) / (span.endInclusive - span.start)).coerceIn(0f, 1f)
    }
}

private fun StickerMark.ink(): Float = when (this) {
    is StickerMark.Lines -> strokes.sumOf { it.ink().toDouble() }.toFloat()
    is StickerMark.Words -> LETTER_INK * text.text.count { !it.isWhitespace() }
}

private fun Stroke.ink(): Float = DOT_INK + points.zipWithNext { a, b -> hypot((b.x - a.x).toFloat(), (b.y - a.y).toFloat()) }.sum()

internal fun DrawScope.drawStrokes(strokes: List<Stroke>, color: Color, square: Rect, unit: Float, share: Float) {
    if (share >= 1f) return strokes.forEach { drawStroke(it, color, square, unit) }
    var left = share * strokes.sumOf { it.ink().toDouble() }.toFloat()
    strokes.forEach { stroke ->
        if (left <= 0f) return
        val ink = stroke.ink()
        drawStroke(stroke, color, square, unit, share = (left / ink).coerceAtMost(1f))
        left -= ink
    }
}

internal fun Path.upTo(share: Float): Path {
    if (share >= 1f) return this
    val measure = PathMeasure().also { it.setPath(this, forceClosed = false) }
    return Path().also { measure.getSegment(0f, measure.length * share, it, startWithMoveTo = true) }
}

internal fun DrawScope.drawWritten(placed: PlacedWords, color: Color, share: Float) {
    val layout = placed.layout
    val chars = layout.layoutInput.text.text
    val letters = chars.indices.filterNot { chars[it].isWhitespace() }
    val written = letters.size * share
    val whole = written.toInt()
    fun box(letter: Int) = layout.getBoundingBox(letters[letter]).translate(placed.topLeft)
    (0 until whole).groupBy { layout.getLineForOffset(letters[it]) }.values.forEach { line ->
        val boxes = line.map(::box)
        clipRect(boxes.minOf { it.left }, boxes.first().top, boxes.maxOf { it.right }, boxes.first().bottom) { drawText(layout, color, placed.topLeft) }
    }
    if (whole < letters.size) {
        val next = box(whole)
        clipRect(next.left, next.top, next.right, next.bottom) { drawText(layout, color, placed.topLeft, alpha = written - whole) }
    }
}
