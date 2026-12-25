package app.fresence.card.sky

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val HEAT_HUE = 32f
private const val HEAT_NIGHT_SHARE = 0.5f
private const val HEAT_GLOW_ALPHA = 0.26f
private const val HEAT_BAND_FIRST = 0.3f
private const val HEAT_BAND_FULL = 0.46f
private const val HEAT_SWAY = 0.06f
private const val HEAT_HAZE_ALPHA = 0.32f
private const val HEAT_TILT_DEGREES = 1.4f
private const val HEAT_TILT_MARGIN = 0.03f
private const val HEAT_PLUME_ALPHA = 0.26f
private const val HEAT_PLUMES = 3
private const val HEAT_PLUME_WIDTH = 0.3f
private const val HEAT_PLUME_HEIGHT = 0.6f
private const val HEAT_PLUME_CELLS = 1.2f
private const val HEAT_HAZE_CELLS = 5f
private const val HEAT_WORLD = 1.4f
private const val HEAT_TEXEL = 2f
private const val HEAT_NOISE_STOPS = 49

private const val ICE_HUE = 205f
private const val RIME_REACH_FIRST = 0.07f
internal const val RIME_REACH = 0.28f
private const val RIME_CORNER_ZONE = 0.3f
private const val FERN_ANGLE = 1.05f
private const val CRUST_EDGE = 0.1f
private val FeatherSpacing = 4.5.dp
private val FeatherStep = 2.4.dp
private val CrustCell = 5.dp
private const val DUST_COUNT = 26

private fun unit01(n: Int): Float {
    val v = sin(n * 12.9898) * 43758.5453
    return (v - floor(v)).toFloat()
}

private fun cycleOf(t: Long, perLoop: Int, seed: Float): Pair<Int, Float> {
    val ticks = t * perLoop
    val x = (ticks % SKY_LOOP_MS).toFloat() / SKY_LOOP_MS + seed
    val whole = floor(x)
    return ((ticks / SKY_LOOP_MS).toInt() + whole.toInt()).mod(perLoop) to x - whole
}

private fun wave(t: Long, perLoop: Int, along: Float): Float = sin(2 * PI * ((t * perLoop % SKY_LOOP_MS).toFloat() / SKY_LOOP_MS + along)).toFloat()

private fun patchAt(x: Float, seed: Int): Float {
    val cell = floor(x).toInt()
    return lerp(unit01(seed + cell), unit01(seed + cell + 1), smoothStep(0f, 1f, x - floor(x)))
}

private fun pulse(p: Float): Float = sin(PI * p).toFloat().let { it * it }

private fun heatTexels(px: Float) = max(2, ceil(px / HEAT_TEXEL).toInt())

private fun noiseStops(cells: Float, depth: Float, seed: Int, envelope: Boolean): Array<Pair<Float, Color>> = Array(HEAT_NOISE_STOPS) { i ->
    val x = i / (HEAT_NOISE_STOPS - 1f)
    val n = 0.65f * patchAt(x * cells, seed) + 0.35f * patchAt(x * cells * 2.3f + 7f, seed + 50)
    val shape = if (envelope) sin(PI * x).toFloat().let { it * sqrt(it) } else 1f
    x to Color.White.copy(alpha = ((1 - depth + depth * n) * shape).coerceIn(0f, 1f))
}

private fun bakeHeat(width: Int, height: Int, noise: Array<Pair<Float, Color>>, vertical: Brush, after: (DrawScope.() -> Unit)? = null): ImageBitmap {
    val image = ImageBitmap(width, height)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), height.toFloat())) {
        drawRect(vertical)
        drawRect(Brush.horizontalGradient(*noise, startX = 0f, endX = width.toFloat()), blendMode = BlendMode.DstIn)
        after?.invoke(this)
    }
    return image
}

internal class HeatSprites(val size: Size, val night: Boolean, val dark: Boolean, val level: Float) {
    val bandHeight = size.height * lerp(HEAT_BAND_FIRST, HEAT_BAND_FULL, level)
    val sway = size.height * HEAT_SWAY
    val hazeHeight = bandHeight + 2 * sway
    val plumeWidth = size.width * HEAT_PLUME_WIDTH
    val plumeHeight = size.height * HEAT_PLUME_HEIGHT
    val haze: ImageBitmap
    val plume: ImageBitmap

    init {
        val strength = lerp(0.45f, 1f, level) * if (night) 0.75f else 1f
        val glowColor = if (night) Color.hsl(18f, 0.85f, 0.5f) else Color.hsl(HEAT_HUE, 0.95f, 0.6f)
        val hazeColor = if (night) Color.hsl(24f, 0.85f, 0.5f) else Color.hsl(40f, 1f, if (dark) 0.76f else 0.86f)
        val plumeColor = if (night) Color.hsl(26f, 0.8f, 0.55f) else Color.hsl(44f, 1f, if (dark) 0.8f else 0.94f)
        val bandTop = sway / hazeHeight
        val hazeAlpha = HEAT_HAZE_ALPHA * strength
        val hazeBrush = Brush.verticalGradient(
            0f to hazeColor.copy(alpha = 0f),
            bandTop to hazeColor.copy(alpha = 0f),
            (bandTop + 1f) / 2 to hazeColor.copy(alpha = hazeAlpha * 0.4f),
            1f to hazeColor.copy(alpha = hazeAlpha),
        )
        val glowBrush = Brush.verticalGradient(
            0f to glowColor.copy(alpha = 0f),
            sway / hazeHeight to glowColor.copy(alpha = 0f),
            1f to glowColor.copy(alpha = HEAT_GLOW_ALPHA * level * if (night) 0.8f else 1f),
        )
        val hazeHeightPx = heatTexels(hazeHeight)
        haze = bakeHeat(heatTexels(size.width * HEAT_WORLD), hazeHeightPx, noiseStops(HEAT_HAZE_CELLS, 0.55f, 31, envelope = false), hazeBrush) {
            drawRect(glowBrush)
        }
        val plumeAlpha = HEAT_PLUME_ALPHA * strength
        val plumeBrush = Brush.verticalGradient(
            0f to plumeColor.copy(alpha = 0f),
            0.25f to plumeColor.copy(alpha = plumeAlpha * 0.35f),
            0.55f to plumeColor.copy(alpha = plumeAlpha),
            0.8f to plumeColor.copy(alpha = plumeAlpha * 0.5f),
            1f to plumeColor.copy(alpha = 0f),
        )
        plume = bakeHeat(heatTexels(plumeWidth), heatTexels(plumeHeight), noiseStops(HEAT_PLUME_CELLS, 0.6f, 77, envelope = true), plumeBrush)
    }
}

internal class HeatCache {
    var sprites: HeatSprites? = null
}

private fun DrawScope.drawSprite(
    image: ImageBitmap,
    src: IntOffset,
    srcSize: IntSize,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    alpha: Float,
    mirror: Boolean = false,
) {
    if (alpha <= 0.01f) return
    val dst = IntOffset(x.roundToInt(), y.roundToInt())
    val dstSize = IntSize(ceil(w).toInt(), ceil(h).toInt())
    if (mirror) {
        scale(-1f, 1f, Offset(x + w / 2, 0f)) { drawImage(image, src, srcSize, dst, dstSize, alpha, filterQuality = FilterQuality.None) }
    } else {
        drawImage(image, src, srcSize, dst, dstSize, alpha, filterQuality = FilterQuality.None)
    }
}

internal fun DrawScope.paintHeat(colors: SkyColors, level: Float, night: Boolean, t: Long, cache: HeatCache, calm: (Offset) -> Float) {
    val unit = density
    val level = level.coerceIn(0f, 1f)
    val levelStep = (level * 20).roundToInt() / 20f
    val sprites = cache.sprites?.takeIf { it.size == size && it.night == night && it.dark == colors.darkTheme && it.level == levelStep }
        ?: HeatSprites(size, night, colors.darkTheme, levelStep).also { cache.sprites = it }
    val width = size.width
    val height = size.height
    val haze = sprites.haze
    val srcWidth = (haze.width / HEAT_WORLD).roundToInt()
    val slack = haze.width - srcWidth
    val calmBelow = listOf(0.2f, 0.5f, 0.8f).map { calm(Offset(width * it, height * 0.85f)) }.average().toFloat()
    val seen = lerp(0.65f, 1f, calmBelow)
    val hazeTop = height - sprites.bandHeight - sprites.sway
    val slow = 0.7f * wave(t, 2, 0.1f) + 0.3f * wave(t, 3, 0.4f)
    val flicker = 1f + 0.15f * wave(t, 4, 0.6f)
    val margin = width * HEAT_TILT_MARGIN
    rotate(HEAT_TILT_DEGREES * wave(t, 3, 0.7f), Offset(width / 2, height)) {
        drawSprite(
            haze,
            IntOffset((slack * (0.5f + 0.5f * wave(t, 1, 0f))).roundToInt(), 0),
            IntSize(srcWidth, haze.height),
            -margin,
            hazeTop + sprites.sway * slow,
            width + 2 * margin,
            sprites.hazeHeight,
            (flicker * seen).coerceIn(0f, 1f),
        )
    }
    val top = height - sprites.bandHeight
    repeat(HEAT_PLUMES) { i ->
        val (cycle, p) = cycleOf(t, 3 + i, unit01(i))
        val w = sprites.plumeWidth * (0.8f + 0.5f * unit01(cycle * 7 + i))
        val x = (0.15f + 0.7f * unit01(cycle * 11 + i * 3 + 5)) * width + wave(t, 5 + i, unit01(i + 60)) * 3f * unit - w / 2
        val y = lerp(height - sprites.plumeHeight * 0.85f, top - sprites.plumeHeight * 0.5f, p)
        val alpha = pulse(p) * calm(Offset(x + w / 2, y + sprites.plumeHeight / 2)) * if (night) HEAT_NIGHT_SHARE + 0.25f else 1f
        val whole = IntSize(sprites.plume.width, sprites.plume.height)
        drawSprite(sprites.plume, IntOffset.Zero, whole, x, y, w, sprites.plumeHeight, alpha, mirror = unit01(cycle * 3 + i) > 0.5f)
    }
}

internal class RimeStroke(val xs: FloatArray, val ys: FloatArray, val width: Float, val alpha: Float) {
    val size get() = xs.size

    fun depth(width: Float, height: Float): Float {
        val x = xs.last()
        val y = ys.last()
        return min(min(x, width - x), min(y, height - y))
    }
}

private class RimeEdge(val x: Float, val y: Float, val dx: Float, val dy: Float, val nx: Float, val ny: Float, val length: Float)

private fun edgesOf(width: Float, height: Float) = listOf(
    RimeEdge(0f, 0f, 1f, 0f, 0f, 1f, width),
    RimeEdge(width, 0f, 0f, 1f, -1f, 0f, height),
    RimeEdge(width, height, -1f, 0f, 0f, -1f, width),
    RimeEdge(0f, height, 0f, -1f, 1f, 0f, height),
)

private fun rotated(x: Float, y: Float, angle: Float): Pair<Float, Float> {
    val c = cos(angle)
    val s = sin(angle)
    return (x * c - y * s) to (x * s + y * c)
}

internal class CrustBlob(val x: Float, val y: Float, val r: Float, val weight: Float)

internal class RimeCrust(val width: Float, val height: Float, val unit: Float, level: Float) {
    val reach = min(width, height) * lerp(RIME_REACH_FIRST, RIME_REACH, level)
    val blobs: List<CrustBlob>
    private val cell = CrustCell.value * unit
    private val cols = (width / cell).toInt() + 2
    private val rows = (height / cell).toInt() + 2
    private val field = FloatArray(cols * rows)

    init {
        val cornerZone = min(width, height) * RIME_CORNER_ZONE
        val keep = lerp(0.5f, 1f, level)
        val list = ArrayList<CrustBlob>()
        edgesOf(width, height).forEachIndexed { e, edge ->
            val count = (edge.length / (reach * 0.3f)).toInt().coerceAtLeast(2)
            for (i in 0 until count) {
                val seed = 500 + e * 500 + i * 3
                val pos = (i + unit01(seed) * 0.8f) * edge.length / count
                val corner = (1 - min(pos, edge.length - pos) / cornerZone).coerceAtLeast(0f)
                if (unit01(seed + 1) > keep + corner) continue
                val r = (reach * (0.55f + 0.75f * unit01(seed + 1)) * (1 + 0.35f * corner)).coerceAtMost(reach * 1.3f)
                list += CrustBlob(edge.x + edge.dx * pos - edge.nx * r * 0.35f, edge.y + edge.dy * pos - edge.ny * r * 0.35f, r, 0.5f + 0.5f * unit01(seed + 2))
            }
        }
        listOf(Offset(0f, 0f), Offset(width, 0f), Offset(width, height), Offset(0f, height)).forEachIndexed { c, at ->
            for (k in 0 until 3) {
                val r = reach * (1.05f + 0.4f * unit01(c * 7 + k + 900))
                list += CrustBlob(at.x, at.y, r, 0.9f)
            }
        }
        blobs = list
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val x = col * cell
                val y = row * cell
                var sum = 0f
                for (b in blobs) {
                    val d = hypot(x - b.x, y - b.y) / b.r
                    if (d < 1f) sum += b.weight * (1 - d) * (1 - d)
                }
                field[row * cols + col] = min(1f, sum * 1.4f)
            }
        }
    }

    fun at(x: Float, y: Float): Float {
        val fx = (x / cell).coerceIn(0f, cols - 1.001f)
        val fy = (y / cell).coerceIn(0f, rows - 1.001f)
        val c = fx.toInt()
        val r = fy.toInt()
        val tx = fx - c
        val ty = fy - r
        val top = lerp(field[r * cols + c], field[r * cols + c + 1], tx)
        val bottom = lerp(field[(r + 1) * cols + c], field[(r + 1) * cols + c + 1], tx)
        return lerp(top, bottom, ty)
    }
}

internal class RimeFeathers(val crust: RimeCrust, val strokes: List<RimeStroke>)

internal fun rimeFeathers(width: Float, height: Float, unit: Float, level: Float): RimeFeathers {
    val level = level.coerceIn(0f, 1f)
    val crust = RimeCrust(width, height, unit, level)
    val reach = crust.reach
    val cornerZone = min(width, height) * RIME_CORNER_ZONE
    val strength = lerp(0.55f, 1f, level)
    val spacing = FeatherSpacing.value * unit
    val step = FeatherStep.value * unit
    val out = ArrayList<RimeStroke>()

    fun stroke(points: List<Offset>, widthPx: Float, alpha: Float) {
        val seen = alpha * strength * smoothStep(CRUST_EDGE, 0.5f, crust.at(points[points.size / 2].x, points[points.size / 2].y))
        if (seen < 0.02f) return
        out += RimeStroke(FloatArray(points.size) { points[it].x }, FloatArray(points.size) { points[it].y }, widthPx, seen)
    }

    fun branch(from: Offset, dx: Float, dy: Float, side: Float, length: Float, twigs: Boolean) {
        val (d0x, d0y) = rotated(dx, dy, side * FERN_ANGLE)
        val b1 = Offset(from.x + d0x * length * 0.5f, from.y + d0y * length * 0.5f)
        val (d1x, d1y) = rotated(d0x, d0y, -side * 0.3f)
        val b2 = Offset(b1.x + d1x * length * 0.3f, b1.y + d1y * length * 0.3f)
        val (d2x, d2y) = rotated(d1x, d1y, -side * 0.35f)
        val b3 = Offset(b2.x + d2x * length * 0.2f, b2.y + d2y * length * 0.2f)
        if (crust.at(b2.x, b2.y) < CRUST_EDGE) return
        stroke(listOf(from, b1, b2, b3), 0.65f * unit, 0.5f)
        if (twigs) {
            val (tx, ty) = rotated(d0x, d0y, -side * FERN_ANGLE)
            val twig = Offset(b1.x + tx * length * 0.38f, b1.y + ty * length * 0.38f)
            stroke(listOf(b1, Offset((b1.x + twig.x) / 2 + d1x * length * 0.04f, (b1.y + twig.y) / 2 + d1y * length * 0.04f), twig), 0.5f * unit, 0.36f)
        }
    }

    edgesOf(width, height).forEachIndexed { e, edge ->
        val count = (edge.length / spacing).toInt()
        for (i in 0 until count) {
            val seed = e * 10_000 + i * 17
            val pos = (i + unit01(seed) * 0.8f) * spacing
            val corner = (1 - min(pos, edge.length - pos) / cornerZone).coerceAtLeast(0f)
            val patch = patchAt(pos / (reach * 0.7f), e * 40)
            if (unit01(seed + 1) > lerp(0.6f, 1f, level) * smoothStep(0.15f, 0.4f, patch + corner * 0.6f)) continue
            val large = corner > 0.35f && unit01(seed + 2) < 0.2f
            val length = if (large) {
                reach * (0.9f + 0.5f * unit01(seed + 3))
            } else {
                reach * (0.15f + 0.55f * unit01(seed + 3) * unit01(seed + 3)) * (0.45f + patch) * (1 + 0.6f * corner)
            }
            val side = if (pos < edge.length - pos) -1f else 1f
            var angle = side * corner * (if (large) 0.7f else 0.3f) + (unit01(seed + 4) - 0.5f) * 0.9f
            val curve = (unit01(seed + 5) - 0.5f) * 0.16f
            var at = Offset(edge.x + edge.dx * pos - edge.nx * 0.5f * unit, edge.y + edge.dy * pos - edge.ny * 0.5f * unit)
            val stem = arrayListOf(at)
            val steps = (length / step).toInt().coerceAtLeast(2)
            val maxBranch = min(length * 0.5f, 3 * spacing)
            for (s in 1..steps) {
                angle += curve + (unit01(seed + 10 + s) - 0.5f) * 0.05f
                val (dx, dy) = rotated(edge.nx, edge.ny, angle)
                val next = Offset(at.x + dx * step, at.y + dy * step)
                if (s > 1 && crust.at(next.x, next.y) < CRUST_EDGE) break
                val taper = 1f - s / steps.toFloat()
                for (leaf in intArrayOf(-1, 1)) {
                    val bs = seed + 100 + s * 3 + leaf
                    if (unit01(bs) < 0.12f) continue
                    val blen = maxBranch * (0.25f + 0.75f * taper) * (0.7f + 0.6f * unit01(bs + 1))
                    branch(at, dx, dy, leaf.toFloat(), blen, twigs = large || length > reach * 0.5f)
                }
                at = next
                stem += at
            }
            if (stem.size > 1) stroke(stem, (if (large) 1f else 0.8f) * unit, 0.5f)
        }
    }
    return RimeFeathers(crust, out)
}

private class RimePalette(
    val milk: Color,
    val milkAlpha: Float,
    val shade: Color,
    val shadeAlpha: Float,
    val ice: Color,
    val iceAlpha: Float,
    val featherShade: Color?,
) {
    companion object {
        fun of(night: Boolean, dark: Boolean) = when {
            night -> RimePalette(Color.hsl(212f, 0.7f, 0.78f), 0.17f, Color.hsl(225f, 0.7f, 0.16f), 0.2f, Color.hsl(208f, 0.75f, 0.88f), 0.85f, null)
            dark -> RimePalette(
                Color.hsl(ICE_HUE, 0.5f, 0.95f),
                0.2f,
                Color.hsl(215f, 0.6f, 0.22f),
                0.14f,
                Color.hsl(ICE_HUE, 0.45f, 0.97f),
                0.9f,
                Color.hsl(215f, 0.6f, 0.25f, 0.25f),
            )
            else -> RimePalette(Color.White, 0.3f, Color.hsl(218f, 0.4f, 0.4f), 0.17f, Color.White, 0.95f, Color.hsl(216f, 0.5f, 0.38f, 0.38f))
        }
    }
}

private data class RimeKey(val w: Int, val h: Int, val level: Int, val night: Boolean, val dark: Boolean, val density: Float, val calm: Any)

internal class BakeCache<K : Any>(private val limit: Int, private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
    private val ready = mutableStateMapOf<K, ImageBitmap>()
    private val pending = HashSet<K>()
    private val lastUse = HashMap<K, Long>()
    private var clock = 0L

    fun get(key: K, bake: () -> ImageBitmap): ImageBitmap? {
        lastUse[key] = clock++
        ready[key]?.let {
            pending.remove(key)
            evictOverLimit()
            return it
        }
        if (pending.add(key)) scope.launch { ready[key] = bake() }
        return ready[key]
    }

    private fun evictOverLimit() {
        while (ready.size > limit) {
            val oldest = ready.keys.minByOrNull { lastUse[it] ?: -1L } ?: return
            ready.remove(oldest)
            lastUse.remove(oldest)
        }
    }
}

private val RimeCache = BakeCache<RimeKey>(limit = 24)

private fun DrawScope.blobBrush(color: Color, alpha: Float, blob: CrustBlob, radius: Float) = Brush.radialGradient(
    0f to color.copy(alpha = alpha),
    0.25f to color.copy(alpha = alpha * 0.56f),
    0.5f to color.copy(alpha = alpha * 0.25f),
    0.75f to color.copy(alpha = alpha * 0.06f),
    1f to color.copy(alpha = 0f),
    center = Offset(blob.x, blob.y),
    radius = radius,
)

internal fun rimeImage(width: Int, height: Int, density: Density, level: Float, night: Boolean, dark: Boolean, calm: (Offset) -> Float): ImageBitmap {
    val image = ImageBitmap(width, height)
    val w = width.toFloat()
    val h = height.toFloat()
    val unit = density.density
    val feathers = rimeFeathers(w, h, unit, level)
    val crust = feathers.crust
    val palette = RimePalette.of(night, dark)
    val strength = lerp(0.6f, 1f, level)
    val path = Path()
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(w, h)) {
        fun seen(blob: CrustBlob) = lerp(0.25f, 1f, calm(Offset(blob.x, blob.y)).let { it * it })
        for (blob in crust.blobs) {
            val radius = blob.r * 1.15f
            drawCircle(blobBrush(palette.shade, palette.shadeAlpha * blob.weight * strength * seen(blob), blob, radius), radius, Offset(blob.x, blob.y))
        }
        for (blob in crust.blobs) {
            val radius = blob.r * 0.9f
            drawCircle(blobBrush(palette.milk, palette.milkAlpha * blob.weight * strength * seen(blob), blob, radius), radius, Offset(blob.x, blob.y))
        }
        val edge = min(w, h) * 0.03f
        val rim = palette.milk.copy(alpha = palette.milkAlpha * 1.6f * level)
        val none = rim.copy(alpha = 0f)
        drawRect(Brush.verticalGradient(0f to rim, 1f to none, startY = 0f, endY = edge), size = Size(w, edge))
        drawRect(Brush.verticalGradient(0f to none, 1f to rim, startY = h - edge, endY = h), Offset(0f, h - edge), Size(w, edge))
        drawRect(Brush.horizontalGradient(0f to rim, 1f to none, startX = 0f, endX = edge), size = Size(edge, h))
        drawRect(Brush.horizontalGradient(0f to none, 1f to rim, startX = w - edge, endX = w), Offset(w - edge, 0f), Size(edge, h))

        val flecks = List(3) { ArrayList<Offset>() }
        val attempts = (w * h / (unit * unit * 14f)).toInt()
        for (k in 0 until attempts) {
            val x = unit01(k * 3 + 70_001) * w
            val y = unit01(k * 3 + 70_002) * h
            val dense = crust.at(x, y)
            if (unit01(k * 3 + 70_003) < dense * dense * 1.2f * strength && calm(Offset(x, y)) > 0.5f) {
                flecks[(unit01(k + 80_000) * 3).toInt()] += Offset(x, y)
            }
        }
        flecks.forEachIndexed { bin, points ->
            drawPoints(points, PointMode.Points, palette.ice.copy(alpha = palette.iceAlpha * (0.3f + 0.2f * bin)), 0.8f * unit, StrokeCap.Round)
        }

        fun drawStrokes(color: Color, alphaScale: Float, shift: Offset) {
            for (stroke in feathers.strokes) {
                val mid = stroke.size / 2
                val visible = stroke.alpha * calm(Offset(stroke.xs[mid], stroke.ys[mid])).let { it * it }
                if (visible < 0.02f) continue
                path.reset()
                path.moveTo(stroke.xs[0] + shift.x, stroke.ys[0] + shift.y)
                for (j in 1 until stroke.size) path.lineTo(stroke.xs[j] + shift.x, stroke.ys[j] + shift.y)
                val style = Stroke(stroke.width, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(path, color.copy(alpha = color.alpha * alphaScale * visible), style = style)
            }
        }
        palette.featherShade?.let { drawStrokes(it, 1f, Offset(0.6f * unit, 0.8f * unit)) }
        drawStrokes(palette.ice, palette.iceAlpha, Offset.Zero)
    }
    return image
}

// Baked off the main thread, so calm must not read the painter.
internal fun DrawScope.paintRime(colors: SkyColors, level: Float, night: Boolean, layout: Any, calm: (Offset) -> Float) {
    val width = max(1, size.width.toInt())
    val height = max(1, size.height.toInt())
    val step = (level.coerceIn(0f, 1f) * 20).roundToInt()
    val dark = colors.darkTheme
    val scale = Density(density)
    val image = RimeCache.get(RimeKey(width, height, step, night, dark, scale.density, layout)) {
        rimeImage(width, height, scale, step / 20f, night, dark, calm)
    } ?: return
    drawImage(image)
}

internal fun DrawScope.paintDust(colors: SkyColors, night: Boolean, t: Long, sceneStart: Float, calm: (Offset) -> Float) {
    val unit = density
    val glint = if (night) {
        Color.hsl(208f, 0.65f, 0.9f)
    } else if (colors.darkTheme) {
        Color.White
    } else {
        Color.hsl(210f, 0.6f, 0.45f)
    }
    repeat(DUST_COUNT) { i ->
        val perLoop = 5 + (unit01(i + 40) * 7).toInt()
        val (cycle, p) = cycleOf(t, perLoop, unit01(i))
        val flare = pulse(p)
        val at = Offset(
            sceneStart + unit01(cycle * 53 + i * 7 + 1) * (size.width - sceneStart),
            unit01(cycle * 37 + i * 11 + 2) * size.height * 0.75f + p * 4f * unit,
        )
        val alpha = flare * calm(at) * 0.9f
        if (alpha <= 0.02f) return@repeat
        val arm = (1.6f + 2.4f * unit01(i + 9)) * unit * (0.6f + 0.4f * flare)
        val width = 0.7f * unit
        drawLine(glint, at - Offset(arm, 0f), at + Offset(arm, 0f), width, StrokeCap.Round, alpha = alpha)
        drawLine(glint, at - Offset(0f, arm), at + Offset(0f, arm), width, StrokeCap.Round, alpha = alpha)
        drawCircle(glint, 0.9f * unit, at, alpha = alpha)
    }
}
