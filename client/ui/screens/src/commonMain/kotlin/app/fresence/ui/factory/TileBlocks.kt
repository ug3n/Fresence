package app.fresence.ui.factory

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.graphics.shapes.Morph
import app.fresence.uikit.LocalNow
import app.fresence.uikit.onMouseHover
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Instant

private const val NANOS_PER_MS = 1_000_000
private const val PROGRESS_MS = 45_000f
private const val ROWS = 5
private const val SHAPE_STEPS = 24
private const val PLATE_TEXT = 0.72f
private const val PLATE_END = 0.45f
private const val TEXT_REACH = 0.66f
private const val PLATE_GONE = 0.92f
private const val SWEEP_MS = 1700
private const val SWEEP_ALPHA = 0.22f
private const val PUSH_UNITS = 7f
private const val PUSH_REACH_UNITS = 6f
private const val PUSH_SHIFT_UNITS = 1.3f
private const val PUSH_SHRINK = 0.42f
private const val PUSH_SHOWS_OVER_PLATE = 0.6f
private const val PUSH_MEMORY = 540f
private const val PUSH_RISE = 150f

/** Milliseconds since `from`, a frame at a time. */
@Composable
private fun rememberRunClock(key: Any, from: () -> Int): State<Int> {
    val ms = remember(key) { mutableIntStateOf(from().coerceAtLeast(0)) }
    LaunchedEffect(ms) {
        val base = ms.intValue
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) ms.intValue = base + withInfiniteAnimationFrameNanos { ((it - start) / NANOS_PER_MS).toInt() }
    }
    return ms
}

private fun smooth(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/** Where the pointer has just been: the blocks near it move apart and close again. */
private class BlocksPush {
    private class Spot(val at: Offset, val ms: Int, val weight: Float)

    private val spots = ArrayDeque<Spot>()
    private var pointer: Offset? = null
    private var since = 0
    private var latest = 0

    fun move(at: Offset) {
        if (pointer == null) since = latest
        pointer = at
    }

    fun leave() {
        pointer = null
    }

    fun tick(ms: Int) {
        latest = ms
        pointer?.let { spots.addFirst(Spot(it, ms, smooth((ms - since) / PUSH_RISE))) }
        while (spots.isNotEmpty() && ms - spots.last().ms >= PUSH_MEMORY) spots.removeLast()
    }

    fun pull(mid: Offset, reach: Float) = smooth(
        spots.maxOfOrNull { it.weight * (1f - (latest - it.ms) / PUSH_MEMORY) * (1f - (mid - it.at).getDistance() / reach).coerceIn(0f, 1f) } ?: 0f,
    )

    fun away(mid: Offset, least: Float) = spots.firstOrNull()?.let { (mid - it.at) / (mid - it.at).getDistance().coerceAtLeast(least) } ?: Offset.Zero
}

/** The morph of a circle into each shape of a block, drawn out once as paths one unit across. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private class BlockShapes {
    private val paths = listOf(
        MaterialShapes.Cookie4Sided,
        MaterialShapes.Clover4Leaf,
        MaterialShapes.Sunny,
        MaterialShapes.Cookie9Sided,
        MaterialShapes.Diamond,
        MaterialShapes.Pill,
        MaterialShapes.SoftBurst,
        MaterialShapes.Arch,
    ).map { shape ->
        val morph = Morph(MaterialShapes.Circle, shape)
        List(SHAPE_STEPS + 1) { morph.toPath(it / SHAPE_STEPS.toFloat()) }
    }

    fun of(column: Int, row: Int) = (column * 7 + row * 3 + column * row % 5) % paths.size

    fun path(kind: Int, morphed: Float) = paths[kind][(morphed * SHAPE_STEPS).roundToInt()]
}

/**
 * M3E shapes that fill the plate of a field while the agent works since `startedAt`, quiet under its words. A pointer
 * pushes them apart and they show through where it is.
 */
@Composable
internal fun Modifier.workingBlocks(startedAt: Instant): Modifier {
    val now = LocalNow.current
    val clock = rememberRunClock(startedAt) { (now.value - startedAt).inWholeMilliseconds.toInt() }
    val colors = MaterialTheme.colorScheme
    val push = remember { BlocksPush() }
    val shapes = remember { BlockShapes() }
    return onMouseHover(push) { at, inside, _ -> if (inside) push.move(at) else push.leave() }.drawBehind {
        val ms = clock.value
        push.tick(ms)
        val level = 1f - exp(-ms / PROGRESS_MS)
        blocks(shapes, ms, level, colors.primary, colors.secondaryContainer, push, overPlate = false)
        val under = colors.surfaceContainerHighest
        drawRect(
            Brush.horizontalGradient(
                0f to under.copy(alpha = PLATE_TEXT),
                TEXT_REACH to under.copy(alpha = PLATE_END),
                PLATE_GONE to Color.Transparent,
            ),
        )
        blocks(shapes, ms, level, colors.primary, colors.secondaryContainer, push, overPlate = true)
    }
}

private fun DrawScope.blocks(shapes: BlockShapes, ms: Int, level: Float, lit: Color, dim: Color, push: BlocksPush, overPlate: Boolean) {
    val cell = size.height / ROWS
    val cols = (size.width / cell).toInt() + 1
    val unit = size.height / PUSH_UNITS
    for (i in 0 until cols) {
        for (j in 0 until ROWS) {
            val home = Offset((i + 0.5f) * cell, (j + 0.5f) * cell)
            val pull = push.pull(home, unit * PUSH_REACH_UNITS)
            if (overPlate && pull <= 0f) continue
            val u = i / cols.toFloat()
            val shimmer = (sin(i * 0.55f - ms / 210f + j * 0.9f) + cos(j * 1.3f + ms / 340f + i * 0.21f) + 2f) / 4f
            val front = ((level - u) * 7f + 0.5f).coerceIn(0f, 1f)
            val side = cell * (0.3f + 0.66f * front * (0.6f + 0.4f * shimmer)) * (1f - PUSH_SHRINK * pull)
            val mid = home + push.away(home, unit) * (pull * unit * PUSH_SHIFT_UNITS)
            val kind = shapes.of(i, j)
            val turn = (if ((i + j) % 2 == 0) 1 else -1) * (ms / 28f + kind * 40f)
            withTransform({
                translate(mid.x - side / 2, mid.y - side / 2)
                rotate(turn, Offset(side / 2, side / 2))
                scale(side, side, Offset.Zero)
            }) {
                drawPath(
                    shapes.path(kind, smooth(front * (shimmer * 1.8f - 0.2f))),
                    lerp(dim, lit, front * shimmer),
                    alpha = (0.35f + 0.55f * front) * if (overPlate) pull * PUSH_SHOWS_OVER_PLATE else 1f,
                )
            }
        }
    }
}

/** The plate of a tile that is not there yet, a light passing over it. */
@Composable
internal fun Modifier.waitingPlate(corner: Dp): Modifier {
    val clock = rememberRunClock(Unit) { 0 }
    val colors = MaterialTheme.colorScheme
    return clip(RoundedCornerShape(corner)).drawBehind {
        drawRect(colors.surfaceContainerHighest)
        val at = (clock.value % SWEEP_MS) / SWEEP_MS.toFloat() * size.width * 2.6f - size.width * 0.8f
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, colors.primary.copy(alpha = SWEEP_ALPHA), Color.Transparent),
                Offset(at - size.width * 0.4f, 0f),
                Offset(at + size.width * 0.4f, size.height * 0.4f),
            ),
        )
    }
}
