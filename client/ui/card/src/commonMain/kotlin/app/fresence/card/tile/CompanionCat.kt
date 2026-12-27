package app.fresence.card.tile

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.TransformResult

enum class CompanionPerch { TOUR, VIEW, TRIM, OFF }

enum class CompanionEyes { OPEN, CLOSED, HAPPY, SQUEEZED }

enum class CompanionCue(val danger: Boolean = false) { LOCKED, VIEW, TRASH(danger = true), TRIM }

data class CompanionPose(
    val shown: Float = 0f,
    val perch: CompanionPerch = CompanionPerch.VIEW,
    val from: CompanionPerch = perch,
    val hop: Float = 1f,
    val eyes: CompanionEyes = CompanionEyes.OPEN,
    val wide: Float = 0f,
    val ears: Float = 0f,
    val lean: Float = 0f,
    val paw: Float = 0f,
    val tail: Float = 0f,
    val squash: Float = 0f,
    val rise: Float = 0f,
    val look: Offset = Offset.Zero,
    val grow: Float = 1f,
    val breath: Float = 0f,
    val twitch: Float = 0f,
    val away: Boolean = false,
    val cue: CompanionCue? = null,
)

val CompanionWidth = 56.dp
const val COMPANION_UNITS = 100f
const val COMPANION_UNITS_TALL = 140f
const val COMPANION_BASE = 112f
const val COMPANION_EYE_LINE = 46f

@Composable
fun CompanionCat(pose: () -> CompanionPose, modifier: Modifier = Modifier, width: Dp = CompanionWidth, edge: Color = MaterialTheme.colorScheme.surface) {
    val colors = MaterialTheme.colorScheme
    val catColors = CatColors(colors.primary, colors.primaryContainer, colors.tertiary, colors.onPrimary, edge)
    Spacer(
        modifier.size(width, width * (COMPANION_UNITS_TALL / COMPANION_UNITS)).drawWithCache {
            val shapes = CatShapes(size.width / COMPANION_UNITS)
            val rim = CatRim.toPx()
            onDrawBehind { drawCompanion(pose(), catColors, rim, shapes) }
        },
    )
}

private class CatColors(val fur: Color, val bib: Color, val accent: Color, val ink: Color, val edge: Color)

private const val EYE_W = 7.5f
private const val EYE_H = 12f
private const val EYE_GAP = 13f
private const val WIDE_GROWTH = 0.18f
private const val INK_LINE = 2.8f
private const val PAW_WIDTH = 15f
private const val TAIL_WIDTH = 9f
private const val EAR_ROUNDING = 6f
private const val INNER_EAR_ROUNDING = 3f
private const val INNER_EAR_SHARE = 0.55f
private const val HEAD_CORNER = 22f
private val Body by lazy {
    MaterialShapes.Arch.transformed { x, y -> TransformResult(24f + x * 52f, 62f + y * (COMPANION_BASE + 1f - 62f)) }
}
private val BibAt = Rect(40f, 64f, 60f, 88f)
private val Nose by lazy { roundedTriangle(Offset(46.5f, 54f), Offset(53.5f, 54f), Offset(50f, 58f), 1.6f) }
private const val SQUASH_X = 0.07f
private const val SQUASH_Y = 0.1f
internal const val HEAD_TURN = 5f
internal const val HEAD_SHIFT = 1.6f
private val LookShift = Offset(3.2f, 2.6f)
private val PawRest = Offset(39f, 104f)
private val PawDown = Offset(0f, 24f)
private const val BREATH_DEPTH = 0.012f
private val EarFlick = Offset(5f, 4f)
internal val CatRim = 1.5.dp

private class CatShapes(u: Float) {
    val body = Body.path(u)
    val head = Path().apply { addRoundRect(RoundRect(Rect(Offset(15f * u, 20f * u), Size(70f * u, 48f * u)), CornerRadius(HEAD_CORNER * u))) }
    val nose = Nose.path(u)
}

private fun roundedTriangle(a: Offset, b: Offset, c: Offset, rounding: Float) =
    RoundedPolygon(floatArrayOf(a.x, a.y, b.x, b.y, c.x, c.y), CornerRounding(rounding, smoothing = 0.6f))

private fun RoundedPolygon.path(u: Float): Path = Path().apply {
    cubics.firstOrNull()?.let { moveTo(it.anchor0X * u, it.anchor0Y * u) }
    cubics.forEach { cubicTo(it.control0X * u, it.control0Y * u, it.control1X * u, it.control1Y * u, it.anchor1X * u, it.anchor1Y * u) }
    close()
}

private fun DrawScope.drawCompanion(pose: CompanionPose, colors: CatColors, rim: Float, shapes: CatShapes) {
    val u = size.width / COMPANION_UNITS
    val p = UnitGrid(u)
    val base = p(COMPANION_UNITS / 2, COMPANION_BASE)
    val paw = p(PawRest.x, PawRest.y) + PawDown * (u * pose.paw)
    val shift = pose.look * (HEAD_SHIFT * u)
    val ears = ears(pose, u)
    fun inHead(block: DrawScope.() -> Unit) = translate(shift.x, shift.y) { rotate(pose.look.x * HEAD_TURN, p(COMPANION_UNITS / 2, 64f), block) }
    fun silhouette(color: Color, rim: Float) {
        val edge = if (rim > 0f) Stroke(2 * rim, join = StrokeJoin.Round) else null
        fun shape(path: Path) {
            drawPath(path, color)
            if (edge != null) drawPath(path, color, style = edge)
        }
        drawTail(if (pose.away) -pose.tail else pose.tail, color, u, rim)
        shape(shapes.body)
        drawLine(color, p(PawRest.x, PawRest.y - 6f), paw, PAW_WIDTH * u + 2 * rim, StrokeCap.Round)
        val restingPaw = COMPANION_UNITS - PawRest.x
        drawLine(color, p(restingPaw, PawRest.y - 6f), p(restingPaw, PawRest.y + 1f), PAW_WIDTH * u + 2 * rim, StrokeCap.Round)
        inHead {
            ears.forEach { shape(it.outline) }
            shape(shapes.head)
        }
    }
    rotate(pose.lean, base) {
        scale(pose.grow * (1f + SQUASH_X * pose.squash), pose.grow * (1f - SQUASH_Y * pose.squash + BREATH_DEPTH * pose.breath), base) {
            silhouette(colors.edge, rim)
            silhouette(colors.fur, 0f)
            if (!pose.away) {
                drawOval(colors.bib, p(BibAt.left, BibAt.top), Size(BibAt.width * u, BibAt.height * u))
                inHead { drawFace(pose, colors, u, ears, shapes) }
            }
        }
    }
}

private fun DrawScope.drawTail(swing: Float, fur: Color, u: Float, rim: Float) {
    val tail = Path().apply {
        moveTo(68f * u, 108f * u)
        cubicTo(90f * u, 112f * u, (99f + 2f * swing) * u, 94f * u, (91f + 7f * swing) * u, (74f - 2f * swing) * u)
    }
    drawPath(tail, fur, style = Stroke(TAIL_WIDTH * u + 2 * rim, cap = StrokeCap.Round))
}

private class Ear(val outline: Path, val inside: Path)

private fun ears(pose: CompanionPose, u: Float) = listOf(1f, -1f).map { side ->
    fun mirrored(x: Float) = if (side > 0) x else COMPANION_UNITS - x
    val flick = if (side < 0) EarFlick * pose.twitch else Offset.Zero
    val outer = Offset(mirrored(17f), 40f)
    val tip = lerp(Offset(mirrored(21f), 4f), Offset(mirrored(15f), 31f), pose.ears) + flick
    val inner = lerp(Offset(mirrored(44f), 24f), Offset(mirrored(30f), 27f), pose.ears)
    val middle = (outer + tip + inner) / 3f
    fun inward(corner: Offset) = middle + (corner - middle) * INNER_EAR_SHARE
    Ear(
        roundedTriangle(outer, tip, inner, EAR_ROUNDING).path(u),
        roundedTriangle(inward(outer) - Offset(0f, 2f), inward(tip), inward(inner), INNER_EAR_ROUNDING).path(u),
    )
}

private fun DrawScope.drawFace(pose: CompanionPose, colors: CatColors, u: Float, ears: List<Ear>, shapes: CatShapes) {
    val p = UnitGrid(u)
    val ink = colors.ink
    ears.forEach { drawPath(it.inside, colors.bib) }
    val line = Stroke(INK_LINE * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val gaze = Offset(pose.look.x * LookShift.x, pose.look.y * LookShift.y)
    for (side in listOf(-1f, 1f)) {
        val center = p(COMPANION_UNITS / 2 + side * EYE_GAP + gaze.x, COMPANION_EYE_LINE + gaze.y)
        when (pose.eyes) {
            CompanionEyes.OPEN -> {
                val grow = 1f + WIDE_GROWTH * pose.wide
                val eye = Size(EYE_W * u * grow, EYE_H * u * grow)
                drawRoundRect(ink, center - Offset(eye.width / 2, eye.height / 2), eye, CornerRadius(eye.width / 2))
            }
            CompanionEyes.CLOSED -> drawLine(ink, center + p(-4.5f, 1f), center + p(4.5f, 1f), INK_LINE * u, StrokeCap.Round)
            CompanionEyes.HAPPY -> drawArc(ink, 200f, 140f, false, center - p(5f, 2f), Size(10f * u, 8f * u), style = line)
            CompanionEyes.SQUEEZED -> drawPath(
                Path().apply {
                    val inward = -side
                    moveTo(center.x - inward * 4f * u, center.y - 4f * u)
                    lineTo(center.x + inward * 3f * u, center.y)
                    lineTo(center.x - inward * 4f * u, center.y + 4f * u)
                },
                ink,
                style = line,
            )
        }
    }
    drawPath(shapes.nose, colors.accent)
}
