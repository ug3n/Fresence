package app.fresence.ui.factory

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.IntSize
import app.fresence.model.scene.TileSketch
import app.fresence.uikit.nextFrame
import app.fresence.uikit.onMouseHover
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val MOSAIC_WHOLE_AT = 1950

private const val UNITS = 381f
private const val PUSH_REACH = 100f
private const val PUSH_SHIFT = 30f
private const val PUSH_SHRINK = 0.42f
private const val PUSH_MEMORY = 540f
private const val PUSH_RISE = 150f
private const val SPREAD = 1.4f
private const val NANOS_PER_MS = 1_000_000

/** Milliseconds since `from`, a frame at a time: endlessly, or up to `end` once the wait has one. */
@Composable
internal fun rememberMosaicClock(key: Any, end: Int? = null, from: () -> Int): State<Int> {
    val ms = remember(key) { mutableIntStateOf(from().coerceAtLeast(0)) }
    LaunchedEffect(ms, end) {
        val base = ms.intValue
        if (end == null) {
            val start = withInfiniteAnimationFrameNanos { it }
            while (true) ms.intValue = base + withInfiniteAnimationFrameNanos { ((it - start) / NANOS_PER_MS).toInt() }
        } else {
            val start = nextFrame { it }
            while (ms.intValue < end) ms.intValue = base + nextFrame { ((it - start) / NANOS_PER_MS).toInt() }
        }
    }
    return ms
}

/** Where the pointer has just been: the blocks near it move apart and close again. */
internal class MosaicPush {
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

internal fun Modifier.pushesMosaic(push: MosaicPush) = onMouseHover(push) { at, inside, _ -> if (inside) push.move(at) else push.leave() }

private class Level(val from: Int, val cells: Int, val delay: Int, val long: Int)

private val Growing = listOf(Level(0, 8, 500, 600), Level(1400, 16, 700, 1000), Level(4100, 32, 900, 1200))

private fun levelsTo(done: Int?): List<Level> {
    if (done == null) return Growing
    val grown = Growing.filter { it.from < done }.ifEmpty { Growing.take(1) }
    return grown + Level(done + 100, grown.last().cells * 2, 250, 350)
}

private class Block(val x: Float, val y: Float, val side: Float, val paint: Color, val corner: Float) {
    fun towards(other: Block, t: Float) = Block(
        x + (other.x - x) * t,
        y + (other.y - y) * t,
        side + (other.side - side) * t,
        lerp(paint, other.paint, t),
        corner + (other.corner - corner) * t,
    )
}

internal fun part(ms: Int, from: Int, long: Int) = ((ms - from).toFloat() / long).coerceIn(0f, 1f)

internal fun smooth(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

private fun smoother(t: Float) = t * t * t * (t * (6f * t - 15f) + 10f)

private fun heat(u: Float, v: Float, time: Float): Float {
    val wave = sin(u * 5f + time * 1.3f) * cos(v * 4f - time) + cos(hypot(u - 0.5f, v - 0.5f) * 11f - time * 2.4f)
    return ((wave + 2f) / 4f).coerceIn(0f, 1f)
}

private fun tone(colors: ColorScheme, heat: Float) = if (heat < 0.5f) {
    lerp(colors.surfaceContainerHighest, colors.secondaryContainer, heat * 2)
} else {
    lerp(colors.secondaryContainer, colors.primary, heat * 2 - 1)
}

/**
 * One field of blocks for the whole wait, dividing as it goes. Once the picture is there, at `done`, the blocks
 * take its colours and close into it.
 */
@Composable
internal fun TileMosaic(
    clock: () -> Int,
    modifier: Modifier = Modifier,
    done: () -> Int? = { null },
    sketch: () -> TileSketch? = { null },
    picture: ImageBitmap? = null,
    push: MosaicPush? = null,
) {
    val colors = MaterialTheme.colorScheme
    val pixels = remember(picture) { picture?.toPixelMap() }
    val tint = remember { SketchTint() }
    Canvas(modifier) {
        val ms = clock()
        push?.tick(ms)
        tint.tell(sketch(), ms)
        val end = done()
        drawRect(colors.surfaceContainerHigh)
        divide(Field(colors, pixels, tint, ms, end, size.width), push)
        val sharp = if (end == null) 0f else smoother(part(ms, end + 1250, 600))
        if (picture != null && sharp > 0f) drawImage(picture, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = sharp)
    }
}

/** The blocks of one frame: where each stands and which colour it has by now. */
private class Field(
    private val colors: ColorScheme,
    private val pixels: PixelMap?,
    private val tint: SketchTint,
    val ms: Int,
    val end: Int?,
    private val width: Float,
) {
    private val closed = if (end == null) 0f else smoother(part(ms, end + 200, 1100))

    private fun colour(u: Float, v: Float): Color {
        val heat = heat(u, v, ms / 1000f)
        val tone = tint.over(tone(colors, heat), u, v, heat, ms)
        if (end == null || pixels == null) return tone
        val turned = smooth(part(ms, end + (hypot(u - 0.5f, v - 0.5f) * 900).toInt(), 450))
        if (turned <= 0f) return tone
        return lerp(tone, pixels[(u * (pixels.width - 1)).roundToInt(), (v * (pixels.height - 1)).roundToInt()], turned)
    }

    fun block(u: Float, v: Float, cells: Int): Block {
        val full = 0.9f * tint.swell(u, v, ms)
        val side = width / cells * (full + (1.03f - full) * closed)
        return Block(u * width, v * width, side, colour(u, v), side * 0.3f * (1f - closed))
    }
}

private fun DrawScope.divide(field: Field, push: MosaicPush?) {
    val levels = levelsTo(field.end)
    val now = levels.indexOfLast { field.ms >= it.from }.coerceAtLeast(0)
    val level = levels[now]
    val cells = levels[(now - 1).coerceAtLeast(0)].cells
    for (cell in 0 until cells * cells) {
        val u = (cell / cells + 0.5f) / cells
        val v = (cell % cells + 0.5f) / cells
        val grown = smoother(part(field.ms, level.from + (hypot(u - 0.5f, v - 0.5f) * level.delay * SPREAD).toInt(), level.long))
        val parent = field.block(u, v, cells)
        when {
            now == 0 -> if (grown > 0f) put(parent, push, grown)

            grown <= 0f -> put(parent, push)

            else -> for (quarter in 0 until 4) {
                val child = field.block(u + (quarter % 2 - 0.5f) / level.cells, v + (quarter / 2 - 0.5f) / level.cells, level.cells)
                put(if (grown >= 1f) child else parent.towards(child, grown), push)
            }
        }
    }
}

private fun DrawScope.put(block: Block, push: MosaicPush?, born: Float = 1f) {
    val unit = size.width / UNITS
    var mid = Offset(block.x, block.y)
    var side = block.side * born
    val pull = push?.pull(mid, PUSH_REACH * unit) ?: 0f
    if (pull > 0f) {
        mid += push!!.away(mid, 18f * unit) * (pull * PUSH_SHIFT * unit)
        side *= 1f - PUSH_SHRINK * pull
    }
    drawRoundRect(block.paint.copy(alpha = born.coerceIn(0f, 1f)), mid - Offset(side / 2, side / 2), Size(side, side), CornerRadius(block.corner))
}
