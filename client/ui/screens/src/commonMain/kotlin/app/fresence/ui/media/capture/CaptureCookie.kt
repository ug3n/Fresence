package app.fresence.ui.media.capture

import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.unit.Dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val COOKIE_SIDES = 9
private const val SQUARE_ROUNDING = 0.12f
private const val PLAIN_UNDER = 0.001f
private const val HALF_TURN = 180f

private val CookieMorph by lazy {
    val square = RoundedPolygon.rectangle(1f, 1f, CornerRounding(SQUARE_ROUNDING), centerX = 0.5f, centerY = 0.5f)
    Morph(square, MaterialShapes.Cookie9Sided)
}

@Immutable
internal data class CookiePlace(val shift: Dp, val turn: Float)

internal fun cookiePlace(flip: Float, discard: Float, spin: Float, travel: Dp, radius: Dp): CookiePlace {
    val shift = travel * (flip.coerceIn(0f, 1f) - discard.coerceIn(0f, 1f))
    return CookiePlace(shift, spin + shift.value / radius.value * HALF_TURN / PI.toFloat())
}

internal fun unwound(spin: Float) = spin % (HALF_TURN * 2 / COOKIE_SIDES)

internal fun cookiePath(plain: Rect, corner: Float, cookie: Float, turn: Float): Path {
    val round = Path().apply { addRoundRect(RoundRect(plain, CornerRadius(corner))) }
    if (cookie <= PLAIN_UNDER) return round
    val part = cookie.coerceAtMost(1f)
    val full = Rect(plain.center, plain.minDimension / 2)
    val box = Rect(
        plain.left + (full.left - plain.left) * part,
        plain.top + (full.top - plain.top) * part,
        plain.right + (full.right - plain.right) * part,
        plain.bottom + (full.bottom - plain.bottom) * part,
    )
    return Path.combine(PathOperation.Intersect, round, morphed(part, box, turn))
}

private fun morphed(progress: Float, box: Rect, degrees: Float): Path {
    val angle = degrees * PI.toFloat() / HALF_TURN
    fun at(x: Float, y: Float): Offset {
        val dx = x - 0.5f
        val dy = y - 0.5f
        val turnedX = dx * cos(angle) - dy * sin(angle)
        val turnedY = dx * sin(angle) + dy * cos(angle)
        return Offset(box.left + (turnedX + 0.5f) * box.width, box.top + (turnedY + 0.5f) * box.height)
    }
    val cubics = CookieMorph.asCubics(progress)
    return Path().apply {
        val start = at(cubics.first().anchor0X, cubics.first().anchor0Y)
        moveTo(start.x, start.y)
        cubics.forEach {
            val first = at(it.control0X, it.control0Y)
            val second = at(it.control1X, it.control1Y)
            val end = at(it.anchor1X, it.anchor1Y)
            cubicTo(first.x, first.y, second.x, second.y, end.x, end.y)
        }
        close()
    }
}
