package app.fresence.ui.season

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.fresence.card.motion.LocalTileMotion
import app.fresence.uikit.eachSlowFrame
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

internal const val SNOW_SETTLE_S = 10f
private const val SNOW_ALPHA = 0.16f
private const val SNOW_SEED = 2027
private const val SNOW_COLUMNS = 6
private const val SNOW_FLAKES = 48
private const val SOFT_EVERY = 9
private const val SOFT_AT = 4
private const val FALL_MIN_DP = 60
private const val FALL_SPREAD_DP = 80
private const val SWAY_HZ = 0.9
private const val TURN_DEG_S = 14f
private const val REST_TURN_DEG = 23f
private const val SOFT_SCALE = 1.25f
private const val NANOS_PER_S = 1_000_000_000f

private val SoftFlake: Path by lazy {
    val star = RoundedPolygon.star(6, innerRadius = 0.42f, rounding = CornerRounding(0.16f), innerRounding = CornerRounding(0.06f))
    Path().apply {
        star.cubics.forEachIndexed { index, cubic ->
            if (index == 0) moveTo(cubic.anchor0X, cubic.anchor0Y)
            cubicTo(cubic.control0X, cubic.control0Y, cubic.control1X, cubic.control1Y, cubic.anchor1X, cubic.anchor1Y)
        }
        close()
    }
}

@Composable
fun SeasonSnow(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = SNOW_ALPHA)
    val seconds = remember { mutableFloatStateOf(0f) }
    var returns by remember { mutableIntStateOf(0) }
    var stopped by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { stopped = true }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (stopped) returns++
        stopped = false
    }
    val moving = LocalTileMotion.current
    LaunchedEffect(returns, moving) { if (moving) fall(seconds) else seconds.floatValue = SNOW_SETTLE_S }
    Spacer(modifier.fillMaxSize().graphicsLayer().drawBehind { snow(color, seconds.floatValue) })
}

internal suspend fun fall(seconds: MutableFloatState) {
    seconds.floatValue = 0f
    val start = withFrameNanos { it }
    eachSlowFrame(running = { seconds.floatValue < SNOW_SETTLE_S }) {
        seconds.floatValue = ((it - start) / NANOS_PER_S).coerceAtMost(SNOW_SETTLE_S)
    }
}

internal fun DrawScope.snow(color: Color, seconds: Float) {
    val random = Random(SNOW_SEED)
    val drift = Random(SNOW_SEED + 1)
    val cellWidth = size.width / SNOW_COLUMNS
    val cellHeight = size.height / (SNOW_FLAKES / SNOW_COLUMNS)
    val left = 1 - (seconds / SNOW_SETTLE_S).coerceIn(0f, 1f)
    val margin = 12.dp.toPx()
    repeat(SNOW_FLAKES) { index ->
        val rest = Offset((index % SNOW_COLUMNS + random.nextFloat()) * cellWidth, (index / SNOW_COLUMNS + random.nextFloat()) * cellHeight)
        val fall = (FALL_MIN_DP + drift.nextFloat() * FALL_SPREAD_DP).dp.toPx()
        val sway = (2 + drift.nextFloat() * 4).dp.toPx() * sin(drift.nextFloat() * 2 * PI + seconds * SWAY_HZ).toFloat()
        val y = rest.y - fall * left * left
        val at = Offset(rest.x + sway * left, (y + margin).mod(size.height + 2 * margin) - margin)
        if (index % SOFT_EVERY == SOFT_AT) {
            val radius = (5 + random.nextInt(3)).dp.toPx() * SOFT_SCALE
            val turn = index * REST_TURN_DEG + seconds * TURN_DEG_S * left
            withTransform({
                translate(at.x, at.y)
                rotate(turn, Offset.Zero)
                scale(radius, radius, Offset.Zero)
            }) { drawPath(SoftFlake, color) }
        } else {
            drawCircle(color, (1.2f + random.nextFloat() * 1.6f).dp.toPx(), at)
        }
    }
}
