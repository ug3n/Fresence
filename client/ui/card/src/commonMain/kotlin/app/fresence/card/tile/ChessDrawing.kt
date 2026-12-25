package app.fresence.card.tile

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import androidx.compose.ui.graphics.Canvas as ImageCanvas

private const val PIECE_VIEWPORT = 24f
private const val PIECE_CORNER = 1f
private const val PIECE_SEAM = 0.5f

internal class PieceOutline(data: String) {
    val path = PathParser().parsePathString(data).toPath()
    val straight = !CurveCommand.containsMatchIn(data)
}

internal class Silhouette(body: List<String>, cuts: List<String>) {
    val body = body.map(::PieceOutline)
    val cuts = cuts.map(::PieceOutline)
}

private fun silhouette(vararg body: String, cuts: List<String> = emptyList()) = Silhouette(body.toList(), cuts)

private val CurveCommand = Regex("[AaCcQqSsTt]")
private const val PIECE_BASE = "M4.5 18h15v3h-15z"

internal val Silhouettes: Map<Char, Silhouette> by lazy {
    mapOf(
        'k' to silhouette("M10.75 1.5h2.5v2h2v2.5h-2v3h-2.5v-3h-2v-2.5h2z", "M6.5 8h11v2.5h-1.5l1.2 9h-10.4l1.2-9h-1.5z", PIECE_BASE),
        'q' to silhouette(
            "M4 7.5l4.5 3.5 3.5-6 3.5 6 4.5-3.5-1.7 12h-12.6z",
            "M4 4.3a1.7 1.7 0 1 1 0 3.4a1.7 1.7 0 1 1 0-3.4z",
            "M12 1.6a1.7 1.7 0 1 1 0 3.4a1.7 1.7 0 1 1 0-3.4z",
            "M20 4.3a1.7 1.7 0 1 1 0 3.4a1.7 1.7 0 1 1 0-3.4z",
            PIECE_BASE,
        ),
        'r' to silhouette("M5.5 3.5h3v2.5h2v-2.5h3v2.5h2v-2.5h3v6h-2l0.6 10h-9.2l0.6-10h-2z", PIECE_BASE),
        'b' to silhouette(
            "M12 2.5C16.2 5.5 17.5 8.2 17.5 10.5 17.5 13 15 14.5 12 14.5S6.5 13 6.5 10.5C6.5 8.2 7.8 5.5 12 2.5z",
            "M9.5 13h5l1.8 6.5h-8.6z",
            PIECE_BASE,
            cuts = listOf("M13.8 5.4l1.3 1.3-3.3 3.3-1.3-1.3z"),
        ),
        'n' to silhouette(
            "M18.2 19.5C18.8 12.5 18 7.5 13.8 4.3L13.25 2.7Q13 2 12.45 2.5L10.6 4.3C7.5 5.3 5.5 8.3 4.2 11.8 3.9 13.3 4.8 14.7 6.3 14.7 7.6 14.7 8.5 14.2 9.6 13.6C10 15.8 8.8 17.8 7.4 19.5Z",
            PIECE_BASE,
            cuts = listOf("M11.3 6.4a1 1 0 1 1 0 2a1 1 0 1 1 0-2z"),
        ),
        'p' to silhouette(
            "M12 1.8a4.3 4.3 0 1 1 0 8.6a4.3 4.3 0 1 1 0-8.6z",
            "M8.4 9.3h7.2v2.6h-7.2z",
            "M7.4 18.5l2-7.5h5.2l2 7.5z",
            "M4.8 17.4h14.4v3.8h-14.4z",
        ),
    )
}

internal fun CacheDrawScope.drawCachedImage(draw: DrawScope.() -> Unit): DrawResult {
    val width = ceil(size.width).toInt()
    val height = ceil(size.height).toInt()
    if (width < 1 || height < 1) return onDrawBehind {}
    val image = ImageBitmap(width, height)
    CanvasDrawScope().draw(this, layoutDirection, ImageCanvas(image), size, draw)
    return onDrawBehind { drawImage(image) }
}

private val PieceLayerBounds = Rect(-PIECE_SEAM, -PIECE_SEAM, PIECE_VIEWPORT + PIECE_SEAM, PIECE_VIEWPORT + PIECE_SEAM)
private val PieceCorners = PathEffect.cornerPathEffect(PIECE_CORNER)
private val PieceLayer = Paint()
private val PieceFill = Paint()
private val PieceSeam = Paint().apply {
    style = PaintingStyle.Stroke
    strokeWidth = PIECE_SEAM
    strokeJoin = StrokeJoin.Round
}
private val PieceCut = Paint().apply { blendMode = BlendMode.Clear }

fun DrawScope.drawPiece(piece: Char, tint: Color, side: Float) = drawSilhouette(Silhouettes.getValue(piece.lowercaseChar()), tint, side)

internal fun DrawScope.drawSilhouette(silhouette: Silhouette, tint: Color, side: Float) {
    scale(side / PIECE_VIEWPORT, pivot = Offset.Zero) {
        drawIntoCanvas { canvas ->
            canvas.saveLayer(PieceLayerBounds, PieceLayer)
            fun PieceOutline.draw(paint: Paint) = canvas.drawPath(path, paint.apply { pathEffect = if (straight) PieceCorners else null })
            PieceFill.color = tint
            PieceSeam.color = tint
            silhouette.body.forEach {
                it.draw(PieceFill)
                it.draw(PieceSeam)
            }
            silhouette.cuts.forEach { it.draw(PieceCut) }
            canvas.restore()
        }
    }
}

class TallyColors(val latest: Color, val earlier: Color, val rule: Color)

private const val PAWN_HEIGHT_SHARE = 0.46f
private const val PAWN_SLOT_REACH = 1.5f
private const val PAWN_RULE_LEVEL = 0.52f
private const val PAWN_BASE_WIDTH = 0.62f
private const val PAWN_BASE_HEIGHT = 0.2f
private const val PAWN_BODY_TOP = 0.58f
private const val PAWN_BODY_BOTTOM = 0.16f
private const val PAWN_BODY_TOP_HALF = 0.13f
private const val PAWN_BODY_BOTTOM_HALF = 0.24f
private const val PAWN_COLLAR_WIDTH = 0.4f
private const val PAWN_COLLAR_HEIGHT = 0.12f
private const val PAWN_COLLAR_LEVEL = 0.52f
private const val PAWN_HEAD_RADIUS = 0.21f
private const val PAWN_HEAD_LEVEL = 0.8f
private val TallyRule = 6.dp

private fun DrawScope.flatPawn(foot: Offset, height: Float, color: Color, up: Boolean) {
    val direction = if (up) -1f else 1f
    fun y(level: Float) = foot.y + direction * level * height
    val baseWidth = height * PAWN_BASE_WIDTH
    val baseHeight = height * PAWN_BASE_HEIGHT
    drawRoundRect(color, Offset(foot.x - baseWidth / 2, minOf(y(0f), y(PAWN_BASE_HEIGHT))), Size(baseWidth, baseHeight), CornerRadius(baseHeight / 2))
    val body = Path().apply {
        moveTo(foot.x - height * PAWN_BODY_BOTTOM_HALF, y(PAWN_BODY_BOTTOM))
        lineTo(foot.x - height * PAWN_BODY_TOP_HALF, y(PAWN_BODY_TOP))
        lineTo(foot.x + height * PAWN_BODY_TOP_HALF, y(PAWN_BODY_TOP))
        lineTo(foot.x + height * PAWN_BODY_BOTTOM_HALF, y(PAWN_BODY_BOTTOM))
        close()
    }
    drawPath(body, color)
    val collarHeight = height * PAWN_COLLAR_HEIGHT
    val collarTop = minOf(y(PAWN_COLLAR_LEVEL), y(PAWN_COLLAR_LEVEL + PAWN_COLLAR_HEIGHT))
    val collarSize = Size(height * PAWN_COLLAR_WIDTH, collarHeight)
    drawRoundRect(color, Offset(foot.x - collarSize.width / 2, collarTop), collarSize, CornerRadius(collarHeight / 2))
    drawCircle(color, height * PAWN_HEAD_RADIUS, Offset(foot.x, y(PAWN_HEAD_LEVEL)))
}

fun DrawScope.drawTally(history: List<Int>, slots: Int, colors: TallyColors) {
    val diffs = history.zipWithNext { a, b -> b - a }
    val step = size.width / slots
    val mid = size.height * PAWN_RULE_LEVEL
    val rule = TallyRule.toPx()
    drawRoundRect(colors.rule, Offset(0f, mid - rule / 2), Size(size.width, rule), CornerRadius(rule / 2))
    val height = minOf(size.height * PAWN_HEIGHT_SHARE, step * PAWN_SLOT_REACH)
    diffs.forEachIndexed { i, diff ->
        val x = step * (slots - diffs.size + i + 0.5f)
        val color = if (i == diffs.lastIndex) colors.latest else colors.earlier
        val won = diff >= 0
        flatPawn(Offset(x, if (won) mid - rule / 2 else mid + rule / 2), height, color, up = won)
    }
}
