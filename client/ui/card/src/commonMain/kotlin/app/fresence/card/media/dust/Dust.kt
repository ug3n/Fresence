package app.fresence.card.media.dust

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.IntOffset
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val DUST_CELL_DP = 3f
private const val DUST_MAX_CELLS = 8000
private const val SWEEP = 0.42f
private const val JITTER = 0.08f
private const val LIFE_MIN = 0.32f
private const val LIFE_MAX = 0.55f
private const val SPEED_MIN_DP = 15f
private const val SPEED_MAX_DP = 70f
private const val WIND_X_DP = 230f
private const val WIND_Y_DP = -380f
private const val WIND_SPREAD = 0.6f
internal const val DUST_SHRINK = 0.6f
private const val VERTS = 6
private const val OPAQUE = -1

internal fun interface TexturedMesh {
    fun Canvas.drawTriangles(positions: FloatArray, uvs: FloatArray, colors: IntArray, vertexCount: Int)
}

internal expect fun texturedMesh(image: ImageBitmap): TexturedMesh

internal interface DustRenderer {
    val failed: Boolean

    fun load(image: ImageBitmap, grains: DustGrains)

    @Composable
    fun Show(progress: () -> Float, onFirstFrame: () -> Unit, modifier: Modifier = Modifier)
}

@Composable
internal expect fun rememberDustRenderer(warm: Boolean): DustRenderer?

internal class DustReach(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val offset get() = IntOffset(-left, -top)
}

internal class DustGrains(val width: Int, val height: Int, density: Float, seed: Int) {
    val cell = max((DUST_CELL_DP * density).roundToInt(), ceil(sqrt(width.toFloat() * height / DUST_MAX_CELLS)).toInt()).coerceAtLeast(1)
    val cols = (width + cell - 1) / cell
    val rows = (height + cell - 1) / cell
    val count = cols * rows
    val rects = FloatArray(count * 4)
    val start = FloatArray(count)
    val life = FloatArray(count)
    val vx = FloatArray(count)
    val vy = FloatArray(count)
    val ax = FloatArray(count)
    val ay = FloatArray(count)
    val reach: DustReach

    init {
        val random = Random(seed)
        for (i in 0 until count) {
            val col = i % cols
            val row = i / cols
            start[i] = col.toFloat() / cols * SWEEP + random.nextFloat() * JITTER
            life[i] = min(LIFE_MIN + random.nextFloat() * (LIFE_MAX - LIFE_MIN), 1f - start[i])
            val direction = random.nextFloat() * 2f * PI.toFloat()
            val speed = (SPEED_MIN_DP + random.nextFloat() * (SPEED_MAX_DP - SPEED_MIN_DP)) * density
            vx[i] = cos(direction) * speed
            vy[i] = sin(direction) * speed
            val gust = 1f - WIND_SPREAD / 2f + random.nextFloat() * WIND_SPREAD
            ax[i] = WIND_X_DP * density * gust
            ay[i] = WIND_Y_DP * density * gust
            rects[i * 4] = (col * cell).toFloat()
            rects[i * 4 + 1] = (row * cell).toFloat()
            rects[i * 4 + 2] = min((col + 1) * cell, width).toFloat()
            rects[i * 4 + 3] = min((row + 1) * cell, height).toFloat()
        }
        val drift = SPEED_MAX_DP * LIFE_MAX * density
        val gust = (1f + WIND_SPREAD / 2f) * LIFE_MAX * LIFE_MAX / 2f * density
        val pad = cell
        reach = DustReach(
            left = ceil(drift).toInt() + pad,
            top = ceil(drift - WIND_Y_DP * gust).toInt() + pad,
            right = ceil(drift + WIND_X_DP * gust).toInt() + pad,
            bottom = ceil(drift).toInt() + pad,
        )
    }
}

internal class Dust(image: ImageBitmap, private val grains: DustGrains) {
    private val mesh = texturedMesh(image)
    private val uvs = FloatArray((grains.count + 1) * VERTS * 2)
    private val positions = FloatArray((grains.count + 1) * VERTS * 2)
    private val colors = IntArray((grains.count + 1) * VERTS)

    fun DrawScope.draw(progress: Float) {
        val g = grains
        val cols = g.cols
        val loose = ceil(progress / SWEEP * cols).toInt().coerceIn(0, cols)
        var shown = 0
        for (row in 0 until g.rows) {
            for (col in 0 until loose) {
                val i = row * cols + col
                val left = g.rects[i * 4]
                val top = g.rects[i * 4 + 1]
                val right = g.rects[i * 4 + 2]
                val bottom = g.rects[i * 4 + 3]
                val local = progress - g.start[i]
                if (local <= 0f) {
                    put(shown++, left, top, right, bottom, left, top, right, bottom, OPAQUE)
                    continue
                }
                val fraction = local / g.life[i]
                if (fraction >= 1f) continue
                val dx = g.vx[i] * local + g.ax[i] * local * local / 2f
                val dy = g.vy[i] * local + g.ay[i] * local * local / 2f
                val half = (right - left) / 2f * (1f - DUST_SHRINK * fraction)
                val cx = (left + right) / 2f + dx
                val cy = (top + bottom) / 2f + dy
                val alpha = ((1f - fraction * fraction) * 255f).roundToInt()
                put(shown++, cx - half, cy - half, cx + half, cy + half, left, top, right, bottom, (alpha shl 24) or 0xFFFFFF)
            }
        }
        if (loose < cols) {
            val left = (loose * g.cell).toFloat()
            put(shown++, left, 0f, g.width.toFloat(), g.height.toFloat(), left, 0f, g.width.toFloat(), g.height.toFloat(), OPAQUE)
        }
        if (shown == 0) return
        drawIntoCanvas { canvas -> with(mesh) { canvas.drawTriangles(positions, uvs, colors, shown * VERTS) } }
    }

    private fun put(index: Int, left: Float, top: Float, right: Float, bottom: Float, u0: Float, v0: Float, u1: Float, v1: Float, color: Int) {
        quad(positions, index, left, top, right, bottom)
        quad(uvs, index, u0, v0, u1, v1)
        colors.fill(color, index * VERTS, index * VERTS + VERTS)
    }
}

private fun quad(into: FloatArray, index: Int, left: Float, top: Float, right: Float, bottom: Float) {
    var at = index * VERTS * 2
    for (corner in QUAD) {
        into[at++] = if (corner and 1 == 0) left else right
        into[at++] = if (corner and 2 == 0) top else bottom
    }
}

private val QUAD = intArrayOf(0, 1, 3, 0, 3, 2)
