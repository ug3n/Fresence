package app.fresence.uikit

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.abs

@Composable
fun PagerDots(
    count: Int,
    position: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.outlineVariant,
    colorAt: (Int) -> Color = { color },
    activeColor: Color = MaterialTheme.colorScheme.primary,
    maxVisible: Int = count,
) {
    val shown = count.coerceAtMost(maxVisible)
    Spacer(
        modifier.size(pagerDotsWidth(shown), DotSize).drawBehind {
            val pos = position().coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())
            val first = pagerDotsFirst(count, shown, pos)
            eachPagerDot(count, pos) { i, start, length, near ->
                if (count <= maxVisible) {
                    drawRoundRect(lerp(colorAt(i), activeColor, near), Offset(start, 0f), Size(length, size.height), CornerRadius(size.height / 2))
                    return@eachPagerDot
                }
                val slot = i - first
                val left = lerp(1f, (0.5f + 0.5f * slot).coerceIn(0f, 1f), first.coerceAtMost(1f))
                val right = lerp(1f, (0.5f + 0.5f * (shown - 1 - slot)).coerceIn(0f, 1f), (count - shown - first).coerceIn(0f, 1f))
                val edge = minOf(left, right)
                if (edge > 0f) {
                    val h = size.height * lerp(edge, 1f, near)
                    val w = lerp(DotSize.toPx() * edge, length, near)
                    val x = start - first * (DotSize + DotGap).toPx() + (length - w) / 2
                    drawRoundRect(lerp(colorAt(i), activeColor, near), Offset(x, (size.height - h) / 2), Size(w, h), CornerRadius(h / 2))
                }
            }
        },
    )
}

// The lengths always add up to pagerDotsWidth(count): the two dots the position sits between trade width.
internal inline fun Density.eachPagerDot(count: Int, position: Float, dot: (index: Int, start: Float, length: Float, near: Float) -> Unit) {
    var start = 0f
    repeat(count) { i ->
        val near = (1f - abs(position - i)).coerceAtLeast(0f)
        val length = lerp(DotSize.toPx(), ActiveDotWidth.toPx(), near)
        dot(i, start, length, near)
        start += length + DotGap.toPx()
    }
}

val PagerState.position: Float get() = currentPage + currentPageOffsetFraction

val DotSize = 8.dp
internal val ActiveDotWidth = 24.dp
internal val DotGap = 6.dp

fun pagerDotsWidth(count: Int): Dp = ActiveDotWidth + (DotSize + DotGap) * (count - 1)

fun pagerDotsFirst(count: Int, shown: Int, position: Float): Float = (position - shown / 2).coerceIn(0f, (count - shown).coerceAtLeast(0).toFloat())

fun Density.pagerDotAt(count: Int, maxVisible: Int, position: Float, x: Float): Int {
    val shown = count.coerceAtMost(maxVisible)
    val first = pagerDotsFirst(count, shown, position)
    val shift = first * (DotSize + DotGap).toPx()
    var closest = 0
    var distance = Float.POSITIVE_INFINITY
    eachPagerDot(count, position) { i, start, length, _ ->
        if (i - first > -1f && i - first < shown) {
            val fromCenter = abs(start - shift + length / 2 - x)
            if (fromCenter < distance) {
                closest = i
                distance = fromCenter
            }
        }
    }
    return closest
}
