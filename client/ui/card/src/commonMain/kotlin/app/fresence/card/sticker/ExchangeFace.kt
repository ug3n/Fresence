package app.fresence.card.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.tile.PolygonShape
import fresence.content.v1.Ink
import kotlin.math.ceil
import kotlin.math.floor

/** The photos of an exchange this viewer may see; a missing one is drawn as its cover. */
data class ExchangeFace(
    val sender: ImageBitmap? = null,
    val friend: ImageBitmap? = null,
    val mine: Boolean = false,
    val asked: Boolean = false,
    val answered: Boolean = false,
    val waiting: Boolean = false,
    val toShoot: Boolean = false,
)

// The question is laid out once on a die cut this wide and scaled with the sticker, so it never rewraps as it grows.
internal const val SHEET = 1000f
internal const val EXCHANGE_QUESTION_WIDTH = 0.36f
internal const val EXCHANGE_QUESTION_HEIGHT = 0.27f
private const val QUESTION_TEXT = 0.082f
private const val QUESTION_TEXT_MIN = 0.04f
private const val QUESTION_SHRINK = 0.92f
private const val QUESTION_LINE = 1.08f
private const val MARK_TEXT = 0.27f
private const val REVEAL_RADIUS = 0.57f

// Below the first width, in dp, the question is unreadable and a question mark stands for it.
private const val WORDS_FROM_DP = 80f
private const val WORDS_OVER_DP = 60f

private const val GLYPH = 0.15f
private const val WAITING_TINT = 0.17f

internal fun exchangeQuestion(measurer: TextMeasurer, font: FontFamily, text: String, share: Float = QUESTION_TEXT): TextLayoutResult {
    var size = share * SHEET
    fun laid() = lobeText(measurer, font, text, size)
    var layout = laid()
    while (layout.size.height > EXCHANGE_QUESTION_HEIGHT * SHEET && size > QUESTION_TEXT_MIN * SHEET) {
        size *= QUESTION_SHRINK
        layout = laid()
    }
    if (layout.size.height <= EXCHANGE_QUESTION_HEIGHT * SHEET) return layout
    return lobeText(measurer, font, text, size, maxLines = (EXCHANGE_QUESTION_HEIGHT * SHEET / (size * QUESTION_LINE)).toInt())
}

private fun lobeText(measurer: TextMeasurer, font: FontFamily, text: String, size: Float, maxLines: Int = Int.MAX_VALUE): TextLayoutResult {
    val width = (EXCHANGE_QUESTION_WIDTH * SHEET).toInt()
    return measurer.measure(
        text,
        TextStyle(fontFamily = font, fontSize = size.sp, lineHeight = (size * QUESTION_LINE).sp, textAlign = TextAlign.Center),
        overflow = TextOverflow.Ellipsis,
        maxLines = maxLines,
        constraints = Constraints(minWidth = width, maxWidth = width),
        density = Density(1f),
    )
}

@Composable
internal fun exchangeArt(art: StickerArt, face: ExchangeFace, open: () -> Float): DrawScope.() -> Unit {
    val pen = rememberMarkPen()
    val paper = tonedPaper(art.paper)
    val ink = paperInk(Ink.INK_BLACK, art.paper)
    val text = questionOf(art.marks.mapNotNull { (it as? StickerMark.Words)?.text })
    val question = remember(pen, text) { exchangeQuestion(pen.measurer, pen.font, text) }
    val mark = remember(pen) { lobeText(pen.measurer, pen.font, "?", MARK_TEXT * SHEET) }
    return {
        val opened = open()
        val unshot: DrawScope.(Path, Rect) -> Unit = { hole, area ->
            drawPath(hole, waiting(paper, ink))
            camera(area.center, area.minDimension * GLYPH, ink)
        }
        val locked: DrawScope.(Path, Rect) -> Unit = { hole, area ->
            drawPath(hole, ink)
            padlock(area.center, area.minDimension * GLYPH, paper)
        }
        pane(ExchangeSenderPane, exchangeSenderCut(), face.sender, if (face.mine) 1f else opened, if (face.toShoot) unshot else locked)
        pane(ExchangeFriendPane, exchangeFriendCut(), face.friend, if (face.asked) 1f else opened, unshot)
        val words = ((size.width / density - WORDS_FROM_DP) / WORDS_OVER_DP).coerceIn(0f, 1f)
        if (words > 0f) inLobe(question, ink, words)
        if (words < 1f) inLobe(mark, ink, 1f - words)
    }
}

private fun waiting(paper: Color, ink: Color) = lerp(paper, ink, WAITING_TINT)

internal fun DrawScope.cameraCover(paper: Color, ink: Color) {
    drawRect(waiting(paper, ink))
    camera(center, size.minDimension * GLYPH, ink)
}

private fun DrawScope.pane(at: Rect, cut: RoundedPolygon, photo: ImageBitmap?, open: Float, cover: DrawScope.(Path, Rect) -> Unit) {
    val area = Rect(at.left * size.width, at.top * size.height, at.right * size.width, at.bottom * size.height)
    val hole = Path().apply {
        addOutline(PolygonShape(cut).createOutline(area.size, layoutDirection, this@pane))
        translate(area.topLeft)
    }
    if (photo == null || open <= 0f) return cover(hole, area)
    clipPath(hole) { centreCropped(photo, area) }
    if (open >= 1f) return
    val wave = Path().apply { addOval(Rect(center, REVEAL_RADIUS * size.width * open)) }
    clipPath(wave, ClipOp.Difference) { cover(hole, area) }
}

private fun DrawScope.centreCropped(image: ImageBitmap, area: Rect) {
    val side = minOf(image.width, image.height)
    val from = IntOffset(floor(area.left).toInt(), floor(area.top).toInt())
    drawImage(
        image,
        srcOffset = IntOffset((image.width - side) / 2, (image.height - side) / 2),
        srcSize = IntSize(side, side),
        dstOffset = from,
        dstSize = IntSize(ceil(area.right).toInt() - from.x, ceil(area.bottom).toInt() - from.y),
        filterQuality = FilterQuality.Medium,
    )
}

internal fun DrawScope.inLobe(layout: TextLayoutResult, ink: Color, alpha: Float) {
    scale(size.width / SHEET, Offset.Zero) {
        val centre = ExchangeAskCentre * SHEET
        drawText(layout, ink, centre - Offset(layout.size.width / 2f, layout.size.height / 2f), alpha)
    }
}

private fun DrawScope.padlock(at: Offset, unit: Float, tint: Color) {
    drawRoundRect(tint, at + Offset(-unit, -0.2f * unit), Size(2f * unit, 1.6f * unit), CornerRadius(0.35f * unit))
    val shackle = Stroke(0.36f * unit)
    drawArc(tint, 180f, 180f, false, at + Offset(-0.65f * unit, -1.15f * unit), Size(1.3f * unit, 1.5f * unit), style = shackle)
    listOf(-0.65f, 0.65f).forEach { side ->
        drawLine(tint, at + Offset(side * unit, -0.4f * unit), at + Offset(side * unit, 0f), shackle.width)
    }
}

private fun DrawScope.camera(at: Offset, unit: Float, tint: Color) {
    val line = Stroke(0.3f * unit)
    drawRoundRect(tint, at + Offset(-1.35f * unit, -0.75f * unit), Size(2.7f * unit, 1.95f * unit), CornerRadius(0.45f * unit), line)
    drawCircle(tint, 0.48f * unit, at + Offset(0f, 0.22f * unit), style = line)
    drawLine(tint, at + Offset(-0.4f * unit, -1.1f * unit), at + Offset(0.4f * unit, -1.1f * unit), 0.45f * unit, StrokeCap.Round)
}
