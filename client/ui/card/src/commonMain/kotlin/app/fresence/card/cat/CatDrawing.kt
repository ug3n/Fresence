package app.fresence.card.cat

import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal class CatInk(val fur: Color, val eye: Color, val soft: Color, val nose: Color)

private const val SOFT_SHARE = 0.32f
private val Nose = Color(0xFFE59AA5)

internal fun ColorScheme.catInk() = CatInk(primary, onPrimary, lerp(primary, onPrimary, SOFT_SHARE), Nose)

internal const val HEAD_HALF = 35f
internal const val HEAD_TALL = 48f
internal const val HEAD_CORNER = 22f
internal const val EARS_TALL = 16f
private const val WIDE = 200f
private const val TALL = 400f
private const val PAW_R = 9.5f
internal const val PAW_TOP = PAW_R - 1.5f
internal const val PAW_BOTTOM = PAW_R - 0.5f
private const val ARM = 13f
private const val ARM_ARCH = -24f
private const val REACH = 14f
private val ShoulderBehind = Offset(-26f, 12f)
private const val BEHIND = 12f
private const val ABOVE = -11f
private const val OVER_AT = 0.5f

internal fun DrawScope.inCat(at: Offset, scale: Float, block: DrawScope.() -> Unit) = withTransform({
    translate(at.x, at.y)
    scale(scale * this@inCat.density, scale * this@inCat.density, Offset.Zero)
}, block)

private fun triangle(a: Offset, b: Offset, c: Offset, rounding: Float): Path {
    val shape = RoundedPolygon(floatArrayOf(a.x, a.y, b.x, b.y, c.x, c.y), CornerRounding(rounding, smoothing = 0.6f))
    return Path().apply {
        shape.cubics.firstOrNull()?.let { moveTo(it.anchor0X, it.anchor0Y) }
        shape.cubics.forEach { cubicTo(it.control0X, it.control0Y, it.control1X, it.control1Y, it.anchor1X, it.anchor1Y) }
        close()
    }
}

private class Ear(val outline: Path, val inside: Path)

private fun ear(side: Float, flat: Float): Ear {
    val outer = lerp(Offset(side * 33f, 21f), Offset(side * 31f, 25f), flat)
    val tip = lerp(Offset(side * 29f, -16f), Offset(side * 58f, 13f), flat)
    val inner = lerp(Offset(side * 6f, 4f), Offset(side * 15f, 3f), flat)
    val middle = (outer + tip + inner) / 3f
    fun inward(corner: Offset) = middle + (corner - middle) * 0.52f
    return Ear(triangle(outer, tip, inner, lerp(6f, 4f, flat)), triangle(inward(outer) - Offset(0f, 2f), inward(tip), inward(inner), 3f))
}

private fun headShape() = Path().apply { addRoundRect(RoundRect(Rect(-HEAD_HALF, 0f, HEAD_HALF, HEAD_TALL), CornerRadius(HEAD_CORNER))) }

private fun DrawScope.head(pose: Pose, ink: CatInk, sway: Float = 0f) {
    translate(pose.turn.x * 2.2f, -pose.up + pose.turn.y * 1.6f) {
        rotate(pose.lean + pose.turn.x * 3f + sway, Offset(0f, HEAD_TALL)) {
            scale(1f + 0.12f * pose.squash, 1f - 0.16f * pose.squash, Offset(0f, HEAD_TALL)) {
                val ears = listOf(ear(-1f, pose.earL), ear(1f, pose.earR))
                val skull = headShape()
                ears.forEach { drawPath(it.outline, ink.fur) }
                drawPath(skull, ink.fur)
                if (pose.facing > 0.01f) {
                    ears.forEach { drawPath(it.inside, ink.soft, alpha = smooth(pose.facing)) }
                    clipPath(skull) { turned(pose.facing) { face(pose, ink) } }
                }
            }
        }
    }
}

private fun DrawScope.turned(facing: Float, block: DrawScope.() -> Unit) {
    val angle = facing * PI.toFloat() / 2
    withTransform({
        translate(HEAD_TALL * cos(angle), 0f)
        scale(sin(angle).coerceAtLeast(0.02f), 1f, Offset.Zero)
    }, block)
}

private fun DrawScope.face(pose: Pose, ink: CatInk) {
    val outline = pose.eyePoints()
    for (side in listOf(-1f, 1f)) {
        val center = Offset(side * 13f + pose.gaze.x * 6f, 25f + pose.gaze.y * 4.5f)
        val eye = Path().apply {
            outline.forEachIndexed { i, at -> if (i == 0) moveTo(center.x + side * at.x, center.y + at.y) else lineTo(center.x + side * at.x, center.y + at.y) }
            close()
        }
        drawPath(eye, ink.eye)
        drawPath(eye, ink.eye, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    translate(pose.turn.x * 4f, pose.turn.y * 3f) {
        whiskers(lerp(ink.fur, ink.eye, 0.4f))
        drawPath(triangle(Offset(-3.5f, 33.5f), Offset(3.5f, 33.5f), Offset(0f, 37.5f), 1.6f), ink.nose)
        val (start, bendL, middle, bendR, end) = pose.mouthPoints()
        val mouth = Path().apply {
            moveTo(start.x, start.y)
            quadraticTo(bendL.x, bendL.y, middle.x, middle.y)
            quadraticTo(bendR.x, bendR.y, end.x, end.y)
        }
        drawPath(mouth, ink.eye, style = Stroke(2.3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.whiskers(color: Color) {
    for (side in listOf(-1f, 1f)) {
        drawLine(color, Offset(side * 20f, 36.5f), Offset(side * 30f, 34.5f), 1.4f, StrokeCap.Round)
        drawLine(color, Offset(side * 20f, 40f), Offset(side * 30f, 41f), 1.4f, StrokeCap.Round)
    }
}

private fun DrawScope.toes(center: Offset, ink: CatInk, alpha: Float) {
    val line = lerp(ink.fur, ink.eye, 0.45f)
    for (dx in listOf(-2.8f, 2.8f)) drawLine(line, center + Offset(dx, 2.5f), center + Offset(dx, 6f), 1.4f, StrokeCap.Round, alpha = alpha)
}

private fun DrawScope.pads(center: Offset, ink: CatInk, alpha: Float) {
    drawOval(ink.soft, center + Offset(-4f, -0.5f), Size(8f, 6f), alpha = alpha)
    for ((dx, dy) in listOf(-5.5f to -3f, 0f to -5.5f, 5.5f to -3f)) drawCircle(ink.soft, 1.9f, center + Offset(dx, dy), alpha = alpha)
}

internal class HeldPaw(val at: Offset, val inFront: Boolean)

internal fun paw(rest: Offset, out: Float): HeldPaw {
    val quarter = PI.toFloat() / 2
    val lift = if (out < OVER_AT) {
        lerp(BEHIND, ABOVE, sin(out / OVER_AT * quarter))
    } else {
        lerp(0f, ABOVE, cos((out - OVER_AT) / (1f - OVER_AT) * quarter))
    }
    return HeldPaw(rest + Offset(0f, lift), inFront = out >= OVER_AT)
}

private fun DrawScope.pad(paw: HeldPaw, ink: CatInk, lifted: Float, behind: Path) {
    val fur = Path().apply {
        addRoundRect(RoundRect(Rect(paw.at - Offset(PAW_R, PAW_TOP), Size(PAW_R * 2, PAW_TOP + PAW_BOTTOM)), CornerRadius(PAW_R - 1f)))
    }
    fun DrawScope.drawn() {
        drawPath(fur, ink.fur)
        pads(paw.at, ink, lifted)
        toes(paw.at, ink, 1f - lifted)
    }
    if (paw.inFront) drawn() else clipPath(behind) { drawn() }
}

private fun DrawScope.arm(paw: Offset, bend: Float, ink: CatInk, behind: Path) {
    val middle = (ShoulderBehind + paw) / 2f
    val elbow = Offset(middle.x - 5f * bend, lerp(middle.y, ARM_ARCH, bend))
    val from = 1f - 0.5f * bend
    val wrist = lerp(lerp(ShoulderBehind, elbow, from), lerp(elbow, paw, from), from)
    clipPath(behind) { limb(ShoulderBehind, elbow, paw, ink) }
    limb(wrist, lerp(elbow, paw, from), paw, ink)
}

private fun DrawScope.limb(from: Offset, bend: Offset, to: Offset, ink: CatInk) {
    val line = Path().apply {
        moveTo(from.x, from.y)
        quadraticTo(bend.x, bend.y, to.x, to.y)
    }
    drawPath(line, ink.fur, style = Stroke(ARM, cap = StrokeCap.Round))
}

internal fun DrawScope.peekingCat(pose: Pose, ink: CatInk, behind: Path) = translate(pose.x, 0f) {
    clipPath(behind) {
        if (pose.up > 38f) drawRoundRect(ink.fur, Offset(-27f, 38f - pose.up), Size(54f, 140f), CornerRadius(26f))
        head(pose, ink)
    }
    paws(pose, ink, behind)
}

internal const val SEAT_DEEP = 2.5f
private const val NOD = 3.2f
private const val SWAY = 5f
private const val WATCHING = 0.35f

private fun sway(ms: Int) = SWAY * sin(PI.toFloat() * ms / (MUSIC_BEAT_MS * 2))

private val SittingBody = Path().apply {
    moveTo(-31f, 3f)
    cubicTo(-34f, -20f, -22f, -52f, 0f, -52f)
    cubicTo(22f, -52f, 34f, -20f, 31f, 3f)
    lineTo(31f, 40f)
    lineTo(-31f, 40f)
    close()
}

internal fun DrawScope.sittingCat(shot: CatShot, ink: CatInk, behind: Path) = translate(shot.pose.x, 0f) {
    val pose = shot.pose
    val groove = shot.groove * lerp(1f, WATCHING, pose.facing)
    clipPath(behind) {
        translate(0f, SEATED - pose.up) { drawPath(SittingBody, ink.fur) }
        translate(0f, NOD * groove * nod(shot.ms)) { head(pose, ink, sway(shot.ms) * groove) }
    }
    clipRect(-WIDE, -pose.up.coerceAtLeast(0f), WIDE, TALL) { hangingTail(shot, ink) }
}

private const val TAIL_LENGTH = 90f
private const val TAIL_LINKS = 90
private const val TAIL_SWING = 0.72f
private const val TAIL_LAG = 2.4f
private const val TAIL_CURL = 0.5f
private val TailRoot = Offset(0f, -7f)

private fun DrawScope.hangingTail(shot: CatShot, ink: CatInk) {
    if (shot.tail <= 0.02f) return
    val phase = shot.ms * PI.toFloat() / MUSIC_BEAT_MS
    val swing = TAIL_SWING * lerp(WATCHING, 1f, shot.groove)
    val step = TAIL_LENGTH * shot.tail / TAIL_LINKS
    var at = TailRoot
    val links = List(TAIL_LINKS + 1) { i ->
        val along = i / TAIL_LINKS.toFloat()
        val angle = PI.toFloat() / 2 - swing * sin(phase - TAIL_LAG * along) * (0.15f + 1.05f * along) - TAIL_CURL * along * along
        at.also { at += Offset(cos(angle), sin(angle)) * step }
    }
    links.forEachIndexed { i, link -> drawCircle(ink.fur, lerp(5.4f, 4f, i / TAIL_LINKS.toFloat()), link) }
}

private fun DrawScope.paws(pose: Pose, ink: CatInk, behind: Path) {
    val left = paw(pose.paw, pose.pawL)
    val bend = smooth((pose.paw - PAW_REST).getDistance() / REACH)
    if (bend > 0f && left.inFront) arm(left.at, bend, ink, behind)
    pad(left, ink, lifted = smooth((-10f - pose.paw.y) / 14f), behind)
    pad(paw(Offset(-PAW_REST.x, PAW_REST.y), pose.pawR), ink, lifted = 0f, behind)
}
