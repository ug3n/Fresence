package app.fresence.card.sky

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.TimeSource

internal const val SPRITE_CELLS = 8
internal const val SPRITE_PX_PER_CELL = 128
private const val SPRITE_WARP = 0.35f
private const val SPRITE_MARCH = 6
private const val SPRITE_MARCH_CELLS = 0.025f
private const val STRIP_ROWS = 16
private const val RAGGED_BASE = 0.22f
private const val RAGGED_EAT = 0.1f
private const val SCUD_RISE_SPAN = 0.12f
private const val TEAR_REACH_CELLS = 0.45f
private const val TEAR_TAPS = 12
private const val TEAR_GAIN = 1.5f
private const val TEAR_STRAND_X = 2
private const val TEAR_STRAND_Y = 9f
private const val TURN = (2 * PI).toFloat()

private fun floorMod(x: Int, y: Int): Int = ((x % y) + y) % y

private fun fade(t: Float) = t * t * t * (t * (t * 6 - 15) + 10)

// The tables are fields: Wasm checks on every read of a file's property that the file is set up, a fifth of the time of a bake.
private class GradientNoise {
    private val gradX = FloatArray(256) { cos(TURN * it / 256f) }
    private val gradY = FloatArray(256) { sin(TURN * it / 256f) }

    private fun corner(ix: Int, iy: Int, period: Int, seed: Int, fx: Float, fy: Float): Float {
        var h = floorMod(ix, period) * 374761393 + iy * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        val g = h and 255
        return gradX[g] * fx + gradY[g] * fy
    }

    fun at(x: Float, y: Float, period: Int, seed: Int): Float {
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fade(fx)
        val uy = fade(fy)
        val a = corner(ix, iy, period, seed, fx, fy)
        val b = corner(ix + 1, iy, period, seed, fx - 1, fy)
        val c = corner(ix, iy + 1, period, seed, fx, fy - 1)
        val d = corner(ix + 1, iy + 1, period, seed, fx - 1, fy - 1)
        val top = a + (b - a) * ux
        return top + (c + (d - c) * ux - top) * uy
    }

    fun layered(x0: Float, y0: Float, seed: Int, octaves: Int): Float {
        var v = 0f
        var a = 0.5f
        var x = x0
        var y = y0
        var period = SPRITE_CELLS
        repeat(octaves) {
            v += a * at(x, y, period, seed + it * 31)
            x *= 2
            y *= 2
            period *= 2
            a *= 0.5f
        }
        return 0.5f + v
    }
}

private class SpriteBake(private val key: SpriteKey) {
    private val noise = GradientNoise()
    private val layer = key.layer
    val w = SPRITE_CELLS * SPRITE_PX_PER_CELL
    val h = (key.cellsTall * SPRITE_PX_PER_CELL).roundToInt().coerceAtLeast(2)
    private val seed = layer.seed.roundToInt()
    private val dens = FloatArray(w * h)
    private val pixels = IntArray(w * h)
    private val base = FloatArray(w) { x ->
        if (!layer.ragged) return@FloatArray 0f
        val px = x.toFloat() / SPRITE_PX_PER_CELL
        val n = 0.5f + 0.7f * noise.at(px * 2, 0.37f, SPRITE_CELLS * 2, seed + 90) + 0.35f * noise.at(px * 5, 0.71f, SPRITE_CELLS * 5, seed + 91)
        -RAGGED_BASE * n.coerceIn(0f, 1f)
    }

    fun rows(): Sequence<() -> Unit> = sequence {
        for (y in 0 until h) yield { fill(y) }
        if (key.tear != 0f) {
            val source = dens.copyOf()
            for (y in 0 until h) yield { tear(source, y) }
        }
        for (y in 0 until h) yield { light(y) }
    }

    fun image(): ImageBitmap = argbBitmap(pixels, w, h)

    fun strips(into: Canvas): Sequence<() -> Unit> = (0 until h step STRIP_ROWS).asSequence().map { top ->
        {
            val bottom = minOf(top + STRIP_ROWS, h)
            val strip = argbBitmap(pixels.copyOfRange(top * w, bottom * w), w, bottom - top)
            into.drawImage(strip, Offset(0f, top.toFloat()), Paint())
        }
    }

    private fun fill(y: Int) {
        val share = y / (h - 1f) * layer.fadeEnd
        val thr = layer.thrTop + (layer.thrBottom - layer.thrTop) * smoothStep(layer.rampTop, layer.rampBottom, share)
        val py = y.toFloat() / SPRITE_PX_PER_CELL
        for (x in 0 until w) {
            val px = x.toFloat() / SPRITE_PX_PER_CELL
            val wx = noise.layered(px + 5.2f, py + 1.3f, seed + 10, 2)
            val wy = noise.layered(px + 1.7f, py + 9.2f, seed + 20, 2)
            val f = noise.layered(px + SPRITE_WARP * (wx - 0.5f), py + SPRITE_WARP * (wy - 0.5f), seed, 6)
            val eat = if (layer.ragged) RAGGED_EAT * smoothStep(layer.fadeStart + base[x], layer.fadeEnd + base[x], share) else 0f
            dens[y * w + x] = ((f - thr - eat) / layer.soft).coerceIn(0f, 1f)
        }
    }

    private fun tear(source: FloatArray, y: Int) {
        val direction = if (key.tear > 0f) 1 else -1
        val reach = TEAR_REACH_CELLS * SPRITE_PX_PER_CELL * abs(key.tear)
        val py = y.toFloat() / SPRITE_PX_PER_CELL
        for (x in 0 until w) {
            val px = x.toFloat() / SPRITE_PX_PER_CELL
            val strand = smoothStep(-0.25f, 0.3f, noise.at(px * TEAR_STRAND_X, py * TEAR_STRAND_Y, SPRITE_CELLS * TEAR_STRAND_X, seed + 50))
            if (strand <= 0f) continue
            var sum = 0f
            for (k in 0..TEAR_TAPS) {
                sum += source[y * w + floorMod(x - (direction * k * reach * strand / TEAR_TAPS).roundToInt(), w)]
            }
            val tail = (sum / (TEAR_TAPS + 1) * TEAR_GAIN).coerceAtMost(1f) * strand
            if (tail > dens[y * w + x]) dens[y * w + x] = tail
        }
    }

    private fun light(y: Int) {
        val step = SPRITE_MARCH_CELLS * SPRITE_PX_PER_CELL
        val share = y / (h - 1f) * layer.fadeEnd
        val flatFade = 1 - smoothStep(layer.fadeStart, layer.fadeEnd, share)
        val riseIn = if (layer.rise < 0f) 1f else smoothStep(layer.rise - SCUD_RISE_SPAN, layer.rise, share)
        for (x in 0 until w) {
            val fadeOut = riseIn * if (layer.ragged) 1 - smoothStep(layer.fadeStart + base[x], layer.fadeEnd + base[x] * 0.6f, share) else flatFade
            val d = dens[y * w + x]
            if (d <= 0f) continue
            var sum = 0f
            for (k in 1..SPRITE_MARCH) {
                val sx = floorMod((x - 0.29f * step * k).roundToInt(), w)
                val sy = (y - 0.96f * step * k).roundToInt().coerceIn(0, h - 1)
                sum += dens[sy * w + sx]
            }
            val light = 0.22f + 0.78f * exp(-sum * 0.55f)
            val alpha = (1 - exp(-d * 3.5f)) * fadeOut
            val l = (light * 255).roundToInt()
            pixels[y * w + x] = ((alpha * 255).roundToInt() shl 24) or (l shl 16) or (l shl 8) or l
        }
    }
}

internal fun bakeSprite(key: SpriteKey): ImageBitmap = with(SpriteBake(key)) {
    rows().forEach { it() }
    image()
}

/** Pauses each time `share` has gone by, so a thread that also draws gets its frames in between. */
internal suspend fun bakeSpriteInTurns(key: SpriteKey, share: Duration, pause: suspend () -> Unit): ImageBitmap = with(SpriteBake(key)) {
    val image = ImageBitmap(w, h)
    var turn = TimeSource.Monotonic.markNow()
    for (step in rows() + strips(Canvas(image))) {
        step()
        if (turn.elapsedNow() < share) continue
        pause()
        turn = TimeSource.Monotonic.markNow()
    }
    image.frozen()
}

internal expect suspend fun bakeSpriteAside(key: SpriteKey): ImageBitmap

internal expect fun argbBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap

/** A finished bitmap that is drawn as it is: Skia copies one that can still change on every draw. */
internal expect fun ImageBitmap.frozen(): ImageBitmap
