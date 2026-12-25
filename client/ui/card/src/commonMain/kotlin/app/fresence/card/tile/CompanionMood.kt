package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp

enum class CompanionMouth { NONE, SMILE, FLAT, WAVY, O }

val SweatTemple = Offset(72f, 23f)
val SweatCheek = Offset(77f, 36f)

data class CompanionMood(
    val eyes: CompanionEyes = CompanionEyes.OPEN,
    val mouth: CompanionMouth = CompanionMouth.FLAT,
    val wide: Boolean = false,
    val whiskers: Boolean = true,
    val blush: Boolean = false,
    val brows: Boolean = false,
    val lids: Boolean = false,
    val shades: Boolean = false,
    val sweat: Offset? = null,
    val hat: Boolean = false,
    val scarf: Boolean = false,
    val shiver: Boolean = false,
    val mist: Boolean = false,
    val bolt: Boolean = false,
    val umbrella: Boolean = false,
    val phone: Boolean = false,
)

private class MoodColors(val fur: Color, val ink: Color, val accent: Color, val accentInk: Color, val edge: Color)

@Composable
fun MoodCat(
    mood: CompanionMood,
    edge: Color,
    width: Dp,
    crop: Float,
    modifier: Modifier = Modifier,
    gaze: Offset = Offset.Zero,
    clipBottom: Boolean = true,
    overlay: DrawScope.(Float) -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val colors = MoodColors(scheme.primary, scheme.onPrimary, scheme.tertiary, scheme.onTertiary, edge)
    val pose = remember(mood.eyes, mood.wide, gaze) { CompanionPose(shown = 1f, eyes = mood.eyes, wide = if (mood.wide) 1f else 0f, look = gaze) }
    val clip = Modifier.drawWithContent {
        clipRect(left = -size.width, top = -size.width, right = size.width * 2, bottom = if (clipBottom) size.height else size.height * 2) {
            this@drawWithContent.drawContent()
        }
    }
    Box(modifier.size(width, width * crop).then(clip)) {
        Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(width, width * (COMPANION_UNITS_TALL / COMPANION_UNITS))) {
            Canvas(Modifier.fillMaxSize()) { drawBackProps(mood, size.width / COMPANION_UNITS) }
            CompanionCat({ pose }, width = width, edge = edge)
            Canvas(Modifier.fillMaxSize()) {
                val u = size.width / COMPANION_UNITS
                drawFront(mood, colors, gaze, u)
                overlay(u)
            }
        }
    }
}

internal val PropMetal = Color(0xFF8C939C)
internal val PropRubber = Color(0xFF3C4148)
internal val PropGlint = Color(0xFFBFD8E0)
internal val PropPompom = Color(0xFFF2F1EA)
private val Hat = Color(0xFFD65A4E)
private val HatDark = Color(0xFFA83E36)
private val Canopy = Color(0xFF5E86A8)
private val CanopyRib = Color(0xFF456C8E)
private val Chill = Color(0xFF5E86A8)
private val Mist = Color(0xFFA9C1D3)
private val Bolt = Color(0xFFF2C200)
private val Sides = listOf(-1f, 1f)
private const val UMBRELLA_LIFT = -10f
private const val UMBRELLA_TILT = -24f
private val UmbrellaGrip = Offset(84f, 50f)
private const val GRIP_PAW = 7f
private const val GRIP_PAW_RIM = 1.6f
private const val TOE_SPREAD = 2.6f / 7f
private const val TOE_WIDTH = 1.3f / 7f
private const val PHONE_PAW = 7.5f
private const val PHONE_PAW_RIM = 1.6f
private val HeadPivot = Offset(COMPANION_UNITS / 2, 64f)

private fun DrawScope.drawBackProps(mood: CompanionMood, u: Float) {
    if (mood.umbrella) drawUmbrella(u)
    if (mood.mist) drawMist(u)
    if (mood.bolt) if (mood.umbrella) scale(-1f, 1f) { drawBolt(u) } else drawBolt(u)
}

private fun DrawScope.drawFront(mood: CompanionMood, colors: MoodColors, gaze: Offset, u: Float) {
    translate(gaze.x * HEAD_SHIFT * u, gaze.y * HEAD_SHIFT * u) {
        rotate(gaze.x * HEAD_TURN, HeadPivot * u) { drawFace(mood, colors, u) }
    }
    if (mood.hat) drawHat(u)
    if (mood.scarf) drawScarf(u)
    if (mood.shiver) drawShiver(u)
    if (mood.umbrella) drawHeldUmbrella(colors, u)
    if (mood.phone) drawHeldPhone(colors, u)
}

private fun DrawScope.drawFace(mood: CompanionMood, colors: MoodColors, u: Float) {
    val p = UnitGrid(u)
    val line = Stroke(2.4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawRect(colors.fur, p(38f, 63f), Size(24f * u, 6f * u))
    if (mood.whiskers) {
        val whisker = lerp(colors.fur, colors.ink, 0.45f)
        for (s in Sides) {
            drawLine(whisker, p(50f + s * 22f, 56f), p(50f + s * 31f, 54f), 1.4f * u, StrokeCap.Round)
            drawLine(whisker, p(50f + s * 22f, 59.5f), p(50f + s * 31f, 60.5f), 1.4f * u, StrokeCap.Round)
        }
    }
    if (mood.blush) for (s in Sides) drawOval(lerp(colors.fur, colors.accent, 0.5f), p(50f + s * 24f - 4f, 53f), Size(8f * u, 4.5f * u))
    if (mood.lids) for (s in Sides) drawRect(colors.fur, p(50f + s * 13f - 5f, 38f), Size(10f * u, 8.6f * u))
    if (mood.brows) for (s in Sides) drawLine(colors.ink, p(50f + s * 8f, 34.5f), p(50f + s * 17f, 37f), 2f * u, StrokeCap.Round)
    if (mood.mouth != CompanionMouth.NONE) drawPath(mouth(mood.mouth, u), colors.ink, style = line)
    if (mood.shades) drawShades(u)
    mood.sweat?.let { drawPath(sweatDrop(it, u), PropGlint) }
}

private fun mouth(shape: CompanionMouth, u: Float) = Path().apply {
    moveTo(50f * u, 58f * u)
    lineTo(50f * u, 60.5f * u)
    when (shape) {
        CompanionMouth.SMILE -> {
            moveTo(42f * u, 59.5f * u)
            quadraticTo(46f * u, 66f * u, 50f * u, 60.5f * u)
            quadraticTo(54f * u, 66f * u, 58f * u, 59.5f * u)
        }
        CompanionMouth.FLAT -> {
            moveTo(44.5f * u, 61.5f * u)
            quadraticTo(47.5f * u, 62.5f * u, 50f * u, 60.5f * u)
            quadraticTo(52.5f * u, 62.5f * u, 55.5f * u, 61.5f * u)
        }
        CompanionMouth.O -> addOval(Rect(Offset(47f * u, 60.5f * u), Size(6f * u, 6f * u)))
        else -> {
            moveTo(43f * u, 62f * u)
            quadraticTo(46.5f * u, 59.5f * u, 50f * u, 62f * u)
            quadraticTo(53.5f * u, 64.5f * u, 57f * u, 62f * u)
        }
    }
}

private fun sweatDrop(at: Offset, u: Float) = Path().apply {
    moveTo((at.x) * u, (at.y) * u)
    cubicTo((at.x + 1f) * u, (at.y + 3.5f) * u, (at.x + 4f) * u, (at.y + 5.5f) * u, (at.x + 4f) * u, (at.y + 9f) * u)
    cubicTo((at.x + 4f) * u, (at.y + 12.5f) * u, (at.x - 4f) * u, (at.y + 12.5f) * u, (at.x - 4f) * u, (at.y + 9f) * u)
    cubicTo((at.x - 4f) * u, (at.y + 5.5f) * u, (at.x - 1f) * u, (at.y + 3.5f) * u, at.x * u, at.y * u)
    close()
}

private fun DrawScope.drawPaw(colors: MoodColors, center: Offset, radius: Float, rim: Float, toes: Boolean) {
    drawCircle(colors.edge, radius + rim, center)
    drawCircle(colors.fur, radius, center)
    if (toes) {
        val toe = lerp(colors.fur, colors.ink, 0.45f)
        for (dx in listOf(-TOE_SPREAD, TOE_SPREAD)) {
            drawLine(toe, center + Offset(dx * radius, -radius), center + Offset(dx * radius, -radius * 0.4f), radius * TOE_WIDTH, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawUmbrella(u: Float) = rotate(UMBRELLA_TILT, UmbrellaGrip * u) {
    fun p(x: Float, y: Float) = Offset((x + UmbrellaGrip.x - 50f) * u, y * u + UMBRELLA_LIFT * u)
    drawLine(PropMetal, p(50f, -18f), UmbrellaGrip * u, 2.4f * u, StrokeCap.Round)
    drawLine(PropMetal, p(50f, -18f), p(50f, -23f), 2f * u, StrokeCap.Round)
    val canopy = Path().apply {
        moveTo(p(2f, 12f).x, p(2f, 12f).y)
        arcTo(Rect(p(2f, -18f), Size(96f * u, 60f * u)), 180f, 180f, false)
        listOf(74f, 50f, 26f, 2f).forEach { x ->
            val dip = p(x + 12f, 19f)
            val end = p(x, 12f)
            quadraticTo(dip.x, dip.y, end.x, end.y)
        }
        close()
    }
    drawPath(canopy, Canopy)
    for (x in listOf(26f, 50f, 74f)) drawLine(CanopyRib, p(50f, -18f), p(x, 11f), 1.3f * u, StrokeCap.Round)
}

private fun DrawScope.drawHeldUmbrella(colors: MoodColors, u: Float) = rotate(UMBRELLA_TILT, UmbrellaGrip * u) {
    drawLine(PropMetal, UmbrellaGrip * u, Offset(UmbrellaGrip.x * u, (12f + UMBRELLA_LIFT) * u), 2.4f * u, StrokeCap.Round)
    drawPaw(colors, UmbrellaGrip * u, GRIP_PAW * u, GRIP_PAW_RIM * u, toes = true)
}

private fun DrawScope.drawHeldPhone(colors: MoodColors, u: Float) {
    val p = UnitGrid(u)
    val rim = CatRim.toPx()
    val body = Rect(p(36f, 70f), Size(28f * u, 34f * u))
    val corner = CornerRadius(5f * u)
    drawRoundRect(colors.edge, body.topLeft - Offset(rim, rim), Size(body.width + 2 * rim, body.height + 2 * rim), CornerRadius(corner.x + rim))
    drawRoundRect(colors.accent, body.topLeft, body.size, corner)
    drawRoundRect(colors.accentInk, p(39f, 73.5f), Size(22f * u, 25f * u), CornerRadius(2.5f * u))
    drawLine(colors.accent, p(47f, 71.8f), p(53f, 71.8f), 1.2f * u, StrokeCap.Round)
    for (x in listOf(39f, 61f)) drawPaw(colors, p(x, 104f), PHONE_PAW * u, rim * PHONE_PAW_RIM, toes = false)
}

private fun DrawScope.drawMist(u: Float) {
    val p = UnitGrid(u)
    drawRoundRect(Mist, p(66f, 4f), Size(38f * u, 10f * u), CornerRadius(5f * u))
    drawCircle(Mist, 8f * u, p(79f, 4f))
    drawCircle(Mist, 6f * u, p(92f, 7f))
    drawRoundRect(Mist, p(-6f, 10f), Size(24f * u, 5f * u), CornerRadius(2.5f * u))
    drawRoundRect(Mist, p(84f, 19f), Size(20f * u, 5f * u), CornerRadius(2.5f * u))
}

private fun DrawScope.drawBolt(u: Float) {
    val bolt = Path().apply {
        moveTo(98f * u, -16f * u)
        lineTo(86f * u, 2f * u)
        lineTo(94f * u, 2f * u)
        lineTo(88f * u, 18f * u)
        lineTo(106f * u, -4f * u)
        lineTo(97f * u, -4f * u)
        lineTo(104f * u, -16f * u)
        close()
    }
    drawPath(bolt, Bolt)
}

private fun DrawScope.drawShades(u: Float) {
    val p = UnitGrid(u)
    for (s in Sides) {
        val left = if (s < 0) 27f else 52f
        drawRoundRect(PropRubber, p(left, 39.5f), Size(21f * u, 14f * u), CornerRadius(6.5f * u))
        drawRoundRect(PropPompom, p(left, 39.5f), Size(21f * u, 14f * u), CornerRadius(6.5f * u), Stroke(1.2f * u))
        val glint = p(50f + s * 14f, 46f)
        drawLine(PropGlint, glint + p(-3.5f, 3f), glint + p(0.5f, -2.5f), 1.4f * u, StrokeCap.Round)
        drawLine(PropPompom, p(50f + s * 23f, 42f), p(50f + s * 32f, 40f), 1.4f * u, StrokeCap.Round)
    }
    drawLine(PropPompom, p(47.5f, 42f), p(52.5f, 42f), 1.6f * u, StrokeCap.Round)
}

private fun DrawScope.drawHat(u: Float) {
    val p = UnitGrid(u)
    val dome = Path().apply {
        moveTo(34f * u, 24f * u)
        cubicTo(34f * u, 9f * u, 42f * u, 3f * u, 50f * u, 3f * u)
        cubicTo(58f * u, 3f * u, 66f * u, 9f * u, 66f * u, 24f * u)
        close()
    }
    drawPath(dome, Hat)
    drawRoundRect(HatDark, p(32f, 20f), Size(36f * u, 8f * u), CornerRadius(3f * u))
    for (x in listOf(38f, 44f, 50f, 56f, 62f)) drawLine(Hat, p(x, 21.5f), p(x, 26.5f), 1.4f * u, StrokeCap.Round)
    drawCircle(PropPompom, 5.5f * u, p(50f, 2.5f))
}

private fun DrawScope.drawScarf(u: Float) {
    val p = UnitGrid(u)
    drawRoundRect(Hat, p(60f, 71f), Size(11f * u, 24f * u), CornerRadius(4f * u))
    for (y in listOf(80f, 87f)) drawLine(HatDark, p(60f, y), p(71f, y), 2f * u)
    drawRoundRect(Hat, p(21f, 66f), Size(58f * u, 11f * u), CornerRadius(5.5f * u))
    for (x in listOf(30f, 40f, 50f)) drawLine(HatDark, p(x, 67.5f), p(x, 75.5f), 1.6f * u, StrokeCap.Round)
}

private fun DrawScope.drawShiver(u: Float) {
    for (s in Sides) {
        val path = Path().apply {
            moveTo((50f + s * 41f) * u, 36f * u)
            lineTo((50f + s * 44f) * u, 41f * u)
            lineTo((50f + s * 41f) * u, 46f * u)
            lineTo((50f + s * 44f) * u, 51f * u)
        }
        drawPath(path, Chill, style = Stroke(1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
