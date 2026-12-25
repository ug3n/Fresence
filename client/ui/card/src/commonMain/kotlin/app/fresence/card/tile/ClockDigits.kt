@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.uikit.theme.flexFamily
import kotlin.math.max
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas

private const val DIGIT_WEIGHT = 600
private const val FULL_ROUND = 100f
private val StripWidths = listOf(100f, 80f, 62f)
private const val MEASURE_SP = 64
private const val INK_ALPHA = 0x40
private const val LINE_GAP = 0.16f
private const val PAIR_GAP = 0.2f
private const val ROW_CAP = 0.86f
private const val MINUTES_ALPHA = 0.55f
private val TilePad = 12.dp
private val NarrowPad = 9.dp

private class DigitGlyph(val layout: TextLayoutResult, val ink: Rect) {
    val advance = layout.size.width.toFloat()
}

private class DigitRun(val glyphs: List<DigitGlyph>) {
    val advance = glyphs.sumOf { it.advance.toDouble() }.toFloat()
    val inkLeft = glyphs.first().ink.left
    val inkRight = advance - glyphs.last().advance + glyphs.last().ink.right
    val inkWidth = inkRight - inkLeft
}

private class DigitFace(val family: FontFamily, zero: DigitGlyph) {
    val top = zero.ink.top
    val height = zero.ink.height
    val zeros = DigitRun(listOf(zero, zero))
}

private class DigitLine(val run: DigitRun, val origin: Offset)

private class ClockBlock(val face: DigitFace, val scale: Float, val hours: DigitLine, val minutes: DigitLine)

private class GlyphCache(private val measurer: TextMeasurer) {
    private val cache = HashMap<Pair<FontFamily, Char>, DigitGlyph>()

    fun glyph(family: FontFamily, char: Char) = cache.getOrPut(family to char) {
        val layout = measurer.measure(char.toString(), TextStyle(fontFamily = family, fontSize = MEASURE_SP.sp), density = Density(1f))
        DigitGlyph(layout, inkBounds(layout))
    }

    fun run(family: FontFamily, text: String) = DigitRun(text.map { glyph(family, it) })
}

private fun inkBounds(layout: TextLayoutResult): Rect {
    val w = layout.size.width
    val h = layout.size.height
    val bitmap = ImageBitmap(w, h)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, GraphicsCanvas(bitmap), Size(w.toFloat(), h.toFloat())) { drawText(layout, Color.Black) }
    val pixels = IntArray(w * h).also { bitmap.readPixels(it) }
    fun inked(x: Int, y: Int) = pixels[y * w + x] ushr 24 > INK_ALPHA
    val rows = (0 until h).filter { y -> (0 until w).any { x -> inked(x, y) } }
    if (rows.isEmpty()) return Rect(0f, 0f, w.toFloat(), h.toFloat())
    val columns = (0 until w).filter { x -> rows.any { y -> inked(x, y) } }
    return Rect(columns.first().toFloat(), rows.first().toFloat(), columns.last() + 1f, rows.last() + 1f)
}

private fun rowWidth(hours: DigitRun, minutes: DigitRun, gap: Float) = hours.advance + gap + minutes.inkRight - hours.inkLeft

private fun clockBlock(size: Size, pad: Float, stacked: Boolean, faces: List<DigitFace>, runs: (DigitFace) -> Pair<DigitRun, DigitRun>): ClockBlock {
    val inner = Rect(pad, pad, max(pad, size.width - pad), max(pad, size.height - pad))
    val target = if (stacked) inner.height / (2 + LINE_GAP) else inner.height * ROW_CAP
    fun units(face: DigitFace) = if (stacked) face.zeros.inkWidth else rowWidth(face.zeros, face.zeros, PAIR_GAP * face.height)
    val face = faces.firstOrNull { target / it.height * units(it) <= inner.width } ?: faces.last()
    val (hours, minutes) = runs(face)
    val actual = if (stacked) max(hours.inkWidth, minutes.inkWidth) else rowWidth(hours, minutes, PAIR_GAP * face.height)
    val scale = minOf(target / face.height, inner.width / units(face), inner.width / actual)
    val cap = face.height * scale
    val center = inner.center
    if (stacked) {
        val top = center.y - cap * (2 + LINE_GAP) / 2
        fun line(run: DigitRun, y: Float) = DigitLine(run, Offset(center.x - (run.inkLeft + run.inkRight) * scale / 2, y - face.top * scale))
        return ClockBlock(face, scale, line(hours, top), line(minutes, top + cap * (1 + LINE_GAP)))
    }
    val left = center.x - rowWidth(hours, minutes, PAIR_GAP * face.height) * scale / 2
    val y = center.y - cap / 2 - face.top * scale
    val hoursX = left - hours.inkLeft * scale
    return ClockBlock(face, scale, DigitLine(hours, Offset(hoursX, y)), DigitLine(minutes, Offset(hoursX + hours.advance * scale + PAIR_GAP * cap, y)))
}

@Composable
internal fun BoxWithConstraintsScope.DigitClock(time: String, layout: ClockLayout, narrow: Boolean, ink: Color) {
    val density = LocalDensity.current
    val size = with(density) { Size(maxWidth.toPx(), maxHeight.toPx()) }
    val pad = with(density) { (if (narrow) NarrowPad else TilePad).toPx() }
    val measurer = rememberTextMeasurer()
    val cache = remember(measurer) { GlyphCache(measurer) }
    val families = StripWidths.map { flexFamily(it, DIGIT_WEIGHT, FULL_ROUND) }
    val faces = families.map { DigitFace(it, cache.glyph(it, '0')) }
    val hoursText = time.substringBefore(':')
    val minutesText = time.substringAfter(':')
    val block = clockBlock(size, pad, layout == ClockLayout.STACKED, faces) { cache.run(it.family, hoursText) to cache.run(it.family, minutesText) }
    val minutesInk = ink.copy(alpha = MINUTES_ALPHA)
    Box(Modifier.fillMaxSize().semantics { text = AnnotatedString(time) }) {
        Canvas(Modifier.fillMaxSize().slot("time")) {
            if (block.scale <= 0f) return@Canvas
            listOf(block.hours to ink, block.minutes to minutesInk).forEach { (line, color) ->
                var x = line.origin.x
                line.run.glyphs.forEach { glyph ->
                    withTransform({
                        translate(x, line.origin.y)
                        scale(block.scale, block.scale, Offset.Zero)
                    }) { drawText(glyph.layout, color) }
                    x += glyph.advance * block.scale
                }
            }
        }
    }
}
