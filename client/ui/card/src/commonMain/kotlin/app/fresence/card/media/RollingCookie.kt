package app.fresence.card.media

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Cubic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Two of the nine lobes a post, so the cookie comes to rest on every post in the same position.
internal const val COOKIE_TURN = 80f
internal val CookieLine = 3.dp
internal const val PREVIEW_DIMMED = 0.6f
private const val DIRECTIONS = 360
private const val POINTS_A_CUBIC = 64

/** How much the cookie rolled to the post [rolled] stands on the post [at]. */
internal fun cookieShare(rolled: Float, at: Int): Float = (1f - abs(rolled - at)).coerceAtLeast(0f)

/** The rounded [frame] at [cookie] 0, a cookie [side] wide in its middle at 1. On the way only the cookie is [turned], the frame stays level. */
internal fun cookiePath(frame: Rect, corner: Float, side: Float, cookie: Float, turned: Float = 0f): Path = Path().apply {
    val rounding = corner.coerceIn(0f, min(frame.width, frame.height) / 2)
    if (cookie <= 0f) {
        addRoundRect(RoundRect(frame, CornerRadius(rounding)))
        return@apply
    }
    repeat(DIRECTIONS) { at ->
        val angle = 2 * PI.toFloat() * at / DIRECTIONS
        val towards = Offset(cos(angle), sin(angle))
        val round = cookieReach(at - turned) * side
        val reach = if (cookie >= 1f) round else lerp(frameReach(towards, frame.size, rounding), round, cookie)
        val point = frame.center + towards * reach
        if (at == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
    }
    close()
}

/** Where the outline of the current post stands: around the [frame] at [cookie] 0, a cookie [side] wide in its middle at 1. */
internal data class CookiePose(val frame: Rect, val corner: Float, val side: Float, val cookie: Float, val turned: Float)

internal fun Modifier.cookieOutline(color: Color, pose: DrawScope.() -> CookiePose?): Modifier = drawBehind {
    val now = pose() ?: return@drawBehind
    val line = CookieLine.toPx()
    drawPath(cookiePath(now.frame.deflate(line / 2), now.corner - line / 2, now.side, now.cookie, now.turned), color, style = Stroke(line))
}

/** Cuts to the rounded rectangle at [cookie] 0 and to a cookie as wide as the height at 1. [inset] keeps the rectangle lower than the cookie. */
internal data class CookieCut(val cookie: Float, val corner: CornerSize, val turned: Float = 0f, val inset: Dp = 0.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val over = with(density) { inset.toPx() }
        val frame = Rect(0f, over, size.width, size.height - over)
        val rounding = corner.toPx(frame.size, density)
        if (cookie <= 0f) return Outline.Rounded(RoundRect(frame, CornerRadius(rounding.coerceAtMost(min(frame.width, frame.height) / 2))))
        return Outline.Generic(cookiePath(frame, rounding, size.height, cookie, turned))
    }
}

private fun frameReach(towards: Offset, frame: Size, corner: Float): Float {
    val x = abs(towards.x)
    val y = abs(towards.y)
    val toEdge = min(frame.width / 2 / x, frame.height / 2 / y)
    val inner = Offset(frame.width / 2 - corner, frame.height / 2 - corner)
    if (toEdge * x <= inner.x || toEdge * y <= inner.y) return toEdge
    val along = x * inner.x + y * inner.y
    return along + sqrt((along * along - inner.getDistanceSquared() + corner * corner).coerceAtLeast(0f))
}

private fun cookieReach(degrees: Float): Float {
    val at = degrees.mod(DIRECTIONS.toFloat())
    val before = floor(at).toInt() % DIRECTIONS
    return lerp(CookieReaches[before], CookieReaches[(before + 1) % DIRECTIONS], at - floor(at))
}

/** From the middle of a cookie one wide to its edge, a value a degree. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val CookieReaches: FloatArray by lazy {
    val edge = MaterialShapes.Cookie9Sided.cubics
        .flatMap { cubic -> List(POINTS_A_CUBIC) { cubic.at(it / POINTS_A_CUBIC.toFloat()) - Offset(0.5f, 0.5f) } }
        .map { (atan2(it.y, it.x) * 180 / PI.toFloat()).mod(DIRECTIONS.toFloat()) to it.getDistance() }
        .sortedBy { it.first }
    FloatArray(DIRECTIONS) { degree ->
        val next = edge.indexOfFirst { it.first >= degree }.coerceAtLeast(0)
        val (after, far) = edge[next]
        val (before, near) = edge[(next - 1).mod(edge.size)]
        val gap = (after - before).mod(DIRECTIONS.toFloat())
        if (gap == 0f) far else lerp(near, far, (degree - before).mod(DIRECTIONS.toFloat()) / gap)
    }
}

private fun Cubic.at(t: Float): Offset {
    val u = 1 - t
    val start = u * u * u
    val first = 3 * u * u * t
    val second = 3 * u * t * t
    val end = t * t * t
    return Offset(
        start * anchor0X + first * control0X + second * control1X + end * anchor1X,
        start * anchor0Y + first * control0Y + second * control1Y + end * anchor1Y,
    )
}
