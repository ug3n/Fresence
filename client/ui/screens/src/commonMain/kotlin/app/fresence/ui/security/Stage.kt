@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.ui.security

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.LocalTilesShown
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.MonoFamily
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration

internal val NodeSize = 56.dp
internal val LabelGap = 16.dp
internal val BadgeSize = 24.dp
internal val BadgeRing = 2.dp
internal val DashPeriod = 12.dp

internal const val LEFT = 0.14f
internal const val MIDDLE = 0.5f
internal const val RIGHT = 0.86f
internal const val NODE_Y = 0.62f

internal const val DASH_MS = 900

internal fun ramp(v: Float, from: Float, to: Float) = ((v - from) / (to - from)).coerceIn(0f, 1f)

internal fun travel(t: Float, from: Float, to: Float) = FastOutSlowInEasing.transform(ramp(t, from, to))

internal fun bump(v: Float, center: Float, radius: Float) = (1f - abs(v - center) / radius).coerceIn(0f, 1f)

internal fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f

internal fun fade(t: Float) = ramp(t, 0f, 0.06f) * (1f - ramp(t, 0.94f, 1f))

internal fun Modifier.at(x: Float, y: Float, dx: Dp = 0.dp, dy: Dp = 0.dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val left = (constraints.maxWidth * x + dx.toPx()).roundToInt() - placeable.width / 2
        placeable.place(
            left.coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0)),
            (constraints.maxHeight * y + dy.toPx()).roundToInt() - placeable.height / 2,
        )
    }
}

internal fun Modifier.at(pos: () -> Offset) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val p = pos()
        val left = (constraints.maxWidth * p.x).roundToInt() - placeable.width / 2
        placeable.place(
            left.coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0)),
            (constraints.maxHeight * p.y).roundToInt() - placeable.height / 2,
        )
    }
}

@Composable
internal fun rememberLoop(durationMs: Int): State<Float> {
    val shown = LocalTilesShown.current
    val limit = LocalAnimationLimit.current
    val loop = remember { Animatable(0f) }
    LaunchedEffect(shown.value, limit) {
        loop.snapTo(0f)
        if (shown.value) loop.play(durationMs, limit)
    }
    return loop.asState()
}

private suspend fun Animatable<Float, AnimationVector1D>.play(durationMs: Int, limit: Duration?) {
    if ((coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f) return
    val cycles = limit?.let { ceil(it.inWholeMilliseconds.toDouble() / durationMs).toInt().coerceAtLeast(1) }
    val spec = tween<Float>(durationMs, easing = LinearEasing)
    val run: suspend () -> Unit = {
        var done = 0
        while (cycles == null || done < cycles) {
            snapTo(0f)
            animateTo(1f, spec)
            done++
        }
    }
    coroutineContext[InfiniteAnimationPolicy]?.onInfiniteOperation(run) ?: run()
}

@Composable
internal fun Station(
    x: Float,
    y: Float,
    icon: String,
    label: String?,
    container: Color,
    ink: Color,
    scale: () -> Float = { 1f },
    litContainer: Color = container,
    litInk: Color = ink,
    lit: (() -> Float)? = null,
) {
    Surface(
        Modifier.at(x, y).graphicsLayer {
            scaleX = scale()
            scaleY = scale()
        }.size(NodeSize),
        shape = CircleShape,
        color = container,
        contentColor = ink,
        shadowElevation = 2.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (lit != null) Box(Modifier.matchParentSize().drawBehind { drawRect(litContainer, alpha = lit()) })
            Symbol(icon, size = NodeSize * 0.46f)
            if (lit != null) Symbol(icon, Modifier.graphicsLayer { alpha = lit() }, size = NodeSize * 0.46f, tint = litInk)
        }
    }
    label?.let {
        Text(
            it,
            Modifier.at(x, y, dy = NodeSize / 2 + LabelGap),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun Badge(x: Float, y: Float, icon: String, container: Color, ink: Color, scale: () -> Float = { 1f }) {
    val visible by remember { derivedStateOf { scale() > 0f } }
    if (!visible) return
    Box(
        Modifier.at(x, y, dx = NodeSize * 0.36f, dy = -NodeSize * 0.36f).graphicsLayer {
            scaleX = scale()
            scaleY = scale()
        }.size(BadgeSize)
            .background(MaterialTheme.colorScheme.surface, CircleShape)
            .padding(BadgeRing)
            .background(container, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Symbol(icon, size = 14.dp, tint = ink) }
}

@Composable
internal fun Links(vararg segments: Pair<Offset, Offset>) {
    val color = MaterialTheme.colorScheme.outlineVariant
    val flow by rememberLoop(DASH_MS)
    Canvas(Modifier.fillMaxSize()) {
        val period = DashPeriod.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(period / 2, period / 2), period * (1f - flow))
        segments.forEach { (a, b) ->
            drawLine(
                color,
                Offset(a.x * size.width, a.y * size.height),
                Offset(b.x * size.width, b.y * size.height),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = dash,
            )
        }
    }
}

@Composable
internal fun Packet(pos: () -> Offset, text: String, icon: String, container: Color, ink: Color, alpha: () -> Float) {
    val background by animateColorAsState(container)
    val foreground by animateColorAsState(ink)
    Surface(
        Modifier.at(pos).graphicsLayer {
            this.alpha = alpha()
        },
        shape = CircleShape,
        color = background,
        contentColor = foreground,
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(icon, size = 16.dp)
            Text(text, style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFamily))
        }
    }
}
