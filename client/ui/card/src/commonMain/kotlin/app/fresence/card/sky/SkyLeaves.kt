package app.fresence.card.sky

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class LeafShape { MAPLE, OAK, BIRCH, BEECH }

internal enum class LeafDepth(val length: Float, val alpha: Float, val resolution: Float, val blurPasses: Int, val lightAlpha: Float, val lightSink: Float) {
    FAR(0.09f, 0.7f, 0.5f, 0, 0.95f, 0.12f),
    MID(0.14f, 0.92f, 0.75f, 0, 1f, 0.08f),
    NEAR(0.21f, 1f, 1f, 2, 1f, 0.03f),
}

internal data class LeafKey(val shape: LeafShape, val tone: Int, val depth: LeafDepth, val back: Boolean, val darkTheme: Boolean)

internal class LeafSpec(
    val depth: LeafDepth,
    val shape: LeafShape,
    val tone: Int,
    val crossings: Int,
    val phase: Float,
    val lane: Float,
    val fall: Float,
    val bobAmp: Float,
    val bobCycles: Int,
    val bobPhase: Float,
    val flipCycles: Int,
    val flipPhase: Float,
    val tumbles: Boolean,
    val baseAngle: Float,
    val spinTurns: Float,
    val wobbleDeg: Float,
    val wobbleCycles: Int,
    val wobblePhase: Float,
)

internal class LeafPose(val progress: Float, val x: Float, val y: Float, val angleDeg: Float, val squash: Float, val back: Boolean)

private const val NEAR_LEAVES = 2
private const val MID_LEAVES = 4
private const val FAR_LEAVES = 3
private const val REFERENCE_WIND_KMPH = 30f
private const val MIN_WIND_PACE = 0.8f
private const val MAX_WIND_PACE = 1.8f
private const val NIGHT_ALPHA = 0.6f
private const val TAU = (2 * PI).toFloat()
private const val HALF_TAU = PI.toFloat()
private const val SPRITE_W = 96
private const val SPRITE_H = 72
private const val BODY_PX = 70f
private const val BASE_X = 13f
private const val CENTER_Y = 36f
private const val SUPERSAMPLE = 3
private const val MIN_FLIP = 0.28f
private const val FLIP_CURVE = 0.6f
private const val FLUTTER_DEPTH = 0.45f
private const val TUMBLE_SHARE = 0.4f
private const val MIN_VISIBLE_ALPHA = 0.01f
private const val SEED_PERIOD = 997
private const val SEED_STRIDE = 1009
private const val WIDE_UNIT_SHARE = 0.3f
private const val STEM_REACH = -0.17f
private const val STEM_HALF_WIDTH = 0.016f
private const val MAPLE_NODE = 0.2f
private const val MAPLE_CORE = 0.15f

private fun frac(x: Float): Float = x - floor(x)

private fun crossingsPerLoop(depth: LeafDepth): Float = when (depth) {
    LeafDepth.FAR -> 2f
    LeafDepth.MID -> 4f
    LeafDepth.NEAR -> 6f
}

private fun flipRange(depth: LeafDepth): IntRange = when (depth) {
    LeafDepth.FAR -> 14..24
    LeafDepth.MID -> 13..22
    LeafDepth.NEAR -> 12..20
}

internal fun leafSpecs(scene: SkyScene, seed: Int = 0): List<LeafSpec> {
    if (!scene.showsLeaves) return emptyList()
    val depths = List(FAR_LEAVES) { LeafDepth.FAR } + List(MID_LEAVES) { LeafDepth.MID } + List(NEAR_LEAVES) { LeafDepth.NEAR }
    return depths.mapIndexed { i, depth ->
        fun roll(k: Int) = hash(i * 17 + k + 300)
        fun tileRoll(k: Int) = hash(i * 17 + k + 300 + seed.mod(SEED_PERIOD) * SEED_STRIDE)
        val flips = flipRange(depth)
        LeafSpec(
            depth = depth,
            shape = LeafShape.entries[(i + (tileRoll(1) * 2).toInt()) % LeafShape.entries.size],
            tone = (i * 5 + (tileRoll(2) * 2).toInt()) % LeafTones.size,
            crossings = (crossingsPerLoop(depth) * (0.85f + 0.5f * roll(3))).roundToInt().coerceAtLeast(1),
            phase = tileRoll(4),
            lane = 0.06f + 0.5f * tileRoll(5),
            fall = 0.18f + 0.22f * roll(6),
            bobAmp = 0.025f + 0.03f * roll(7),
            bobCycles = 3 + (roll(8) * 4).toInt(),
            bobPhase = tileRoll(9),
            flipCycles = flips.first + (roll(10) * (flips.last - flips.first + 1)).toInt().coerceAtMost(flips.last - flips.first),
            flipPhase = tileRoll(11),
            tumbles = depth == LeafDepth.NEAR || roll(18) < TUMBLE_SHARE,
            baseAngle = tileRoll(12) * 360f,
            spinTurns = (0.4f + 0.8f * roll(13)) * if (roll(14) < 0.5f) -1 else 1,
            wobbleDeg = 25f + 30f * roll(15),
            wobbleCycles = 8 + (roll(16) * 7).toInt(),
            wobblePhase = tileRoll(17),
        )
    }
}

internal fun leafPace(windKmph: Float): Float = (windKmph / REFERENCE_WIND_KMPH).coerceIn(MIN_WIND_PACE, MAX_WIND_PACE)

internal fun LeafSpec.poseAt(driftMs: Long, margin: Float, blownMs: Double = driftMs.toDouble(), lean: Float = 1f): LeafPose {
    val turns = driftMs.toFloat() / SKY_LOOP_MS
    val progress = (blownMs / SKY_LOOP_MS * crossings + phase).mod(1.0).toFloat()
    val along = -margin + (1 + 2 * margin) * progress
    val flip = cos(TAU * (flipCycles * turns + flipPhase))
    val width = abs(flip).pow(FLIP_CURVE)
    return LeafPose(
        progress = progress,
        x = along,
        y = lane + fall * (0.5f + lean * (progress - 0.5f)) + bobAmp * sin(TAU * (bobCycles * turns + bobPhase)),
        angleDeg = baseAngle + spinTurns * 360f * progress + wobbleDeg * sin(TAU * (wobbleCycles * turns + wobblePhase)),
        squash = if (tumbles) MIN_FLIP + (1 - MIN_FLIP) * width else 1 - FLUTTER_DEPTH * (1 - width),
        back = tumbles && flip < 0,
    )
}

internal fun DrawScope.drawLeafFall(
    leaves: List<LeafSpec>,
    sprites: LeafSprites,
    darkTheme: Boolean,
    day: Boolean,
    driftMs: Long,
    blownMs: Double = driftMs.toDouble(),
    lean: Float = 1f,
    calm: (Offset) -> Float,
) {
    val unit = maxOf(size.minDimension, size.maxDimension * WIDE_UNIT_SHARE)
    leaves.forEach { leaf ->
        val length = unit * leaf.depth.length
        val pose = leaf.poseAt(driftMs, length / size.width, blownMs, lean)
        val center = Offset(pose.x * size.width, pose.y * size.height)
        val alpha = (if (darkTheme) leaf.depth.alpha else leaf.depth.lightAlpha) * (if (day) 1f else NIGHT_ALPHA) * calm(center)
        if (alpha < MIN_VISIBLE_ALPHA) return@forEach
        val image = sprites.get(LeafKey(leaf.shape, leaf.tone, leaf.depth, back = pose.back, darkTheme)) ?: return@forEach
        val k = length / (BODY_PX * leaf.depth.resolution)
        withTransform({
            translate(center.x, center.y)
            rotate(pose.angleDeg, Offset.Zero)
            scale(k, k * pose.squash, Offset.Zero)
        }) {
            drawImage(
                image,
                IntOffset.Zero,
                IntSize(image.width, image.height),
                IntOffset(-image.width / 2, -image.height / 2),
                IntSize(image.width, image.height),
                alpha,
                filterQuality = FilterQuality.Low,
            )
        }
    }
}

internal class LeafSprites(
    private val inline: Boolean = false,
    private val pixelsOf: (LeafKey) -> IntArray = ::bakeLeafPixels,
    bakeOn: CoroutineDispatcher = Dispatchers.Default,
) {
    private val ready = mutableStateMapOf<LeafKey, ImageBitmap>()
    private val inlineBaked = HashMap<LeafKey, ImageBitmap>()
    private val pending = HashSet<LeafKey>()
    private val scope = CoroutineScope(SupervisorJob() + bakeOn)

    var bakes = 0
        private set

    fun get(key: LeafKey): ImageBitmap? {
        if (inline) {
            return inlineBaked.getOrPut(key) {
                bakes++
                bake(key)
            }
        }
        return ready[key] ?: run {
            if (pending.add(key)) {
                bakes++
                scope.launch { ready[key] = bake(key) }
            }
            null
        }
    }

    private fun bake(key: LeafKey): ImageBitmap {
        val (w, h) = leafSpriteSize(key.depth)
        return argbBitmap(pixelsOf(key), w, h)
    }
}

internal fun leafSpriteSize(depth: LeafDepth): Pair<Int, Int> = (SPRITE_W * depth.resolution).roundToInt() to (SPRITE_H * depth.resolution).roundToInt()

private class Hsl(val hue: Float, val saturation: Float, val lightness: Float)

private val LeafTones = listOf(
    Hsl(8f, 0.7f, 0.4f),
    Hsl(17f, 0.82f, 0.46f),
    Hsl(28f, 0.9f, 0.5f),
    Hsl(40f, 0.9f, 0.48f),
    Hsl(50f, 0.82f, 0.52f),
    Hsl(22f, 0.55f, 0.33f),
)
private const val DARK_THEME_LIFT = 0.07f

private fun toneColor(tone: Int, darkTheme: Boolean, depth: LeafDepth): Color {
    val hsl = LeafTones[tone % LeafTones.size]
    return Color.hsl(hsl.hue, hsl.saturation, hsl.lightness + if (darkTheme) DARK_THEME_LIFT else -depth.lightSink)
}

private val BrownTip = Color(0xFF6A3A18)
private val StemColor = Color(0xFF5A3A20)
private val BackTan = Color(0xFFA88460)

private class MapleLobe(angleDeg: Float, val length: Float, val width: Float) {
    val cos = cos(angleDeg * HALF_TAU / 180f)
    val sin = sin(angleDeg * HALF_TAU / 180f)
}

private val MapleLobes = listOf(
    MapleLobe(0f, 0.72f, 0.16f),
    MapleLobe(48f, 0.55f, 0.14f),
    MapleLobe(-48f, 0.55f, 0.14f),
    MapleLobe(100f, 0.26f, 0.09f),
    MapleLobe(-100f, 0.26f, 0.09f),
)

private fun lobeProfile(q: Float): Float = sin(HALF_TAU * q.pow(0.6f)).pow(0.9f)

private fun mapleReach(lobe: MapleLobe, a: Float, b: Float): Pair<Float, Float> {
    val da = a - MAPLE_NODE
    val along = da * lobe.cos + b * lobe.sin
    val across = -da * lobe.sin + b * lobe.cos
    return along to across
}

private fun mapleHit(a: Float, b: Float): Boolean {
    if (hypot(a - MAPLE_NODE, b) < MAPLE_CORE) return true
    return MapleLobes.any { lobe ->
        val (along, across) = mapleReach(lobe, a, b)
        along in 0f..lobe.length &&
            abs(across) <= lobe.width * lobeProfile(along / lobe.length) * (1 + 0.16f * (abs(sin(along * 45f)) - 0.6f))
    }
}

private fun halfWidth(shape: LeafShape, s: Float, side: Float): Float {
    if (s <= 0f || s >= 1f) return 0f
    val round = HALF_TAU
    return when (shape) {
        LeafShape.BIRCH -> 0.29f * sin(round * s.pow(0.75f)).pow(0.8f) * (1 + 0.1f * (abs(sin(s * 30f + side)) - 0.5f))
        LeafShape.BEECH -> 0.2f * sin(round * s.pow(0.9f)).pow(0.75f)
        LeafShape.OAK -> {
            val lobe = 0.5f + 0.5f * cos(TAU * 4f * (s - 0.1f + if (side < 0) 0.125f else 0f))
            0.27f * sin(round * s.pow(0.85f)).pow(0.7f) * (0.68f + 0.32f * lobe)
        }
        LeafShape.MAPLE -> 0f
    }
}

private fun leafHit(shape: LeafShape, a: Float, b: Float): Boolean =
    if (shape == LeafShape.MAPLE) mapleHit(a, b) else abs(b) <= halfWidth(shape, a, if (b < 0) -1f else 1f)

private fun stemHit(shape: LeafShape, a: Float, b: Float): Boolean =
    a in STEM_REACH..(if (shape == LeafShape.MAPLE) MAPLE_NODE else 0.02f) && abs(b) < STEM_HALF_WIDTH

private fun veinAt(shape: LeafShape, a: Float, b: Float): Float {
    if (shape == LeafShape.MAPLE) {
        return MapleLobes.maxOf { lobe ->
            val (along, across) = mapleReach(lobe, a, b)
            if (along < 0f || along > lobe.length * 0.85f) 0f else 1 - smoothStep(0.006f, 0.016f, abs(across))
        }
    }
    val mid = if (a in 0f..0.95f) 1 - smoothStep(0.008f, 0.018f, abs(b)) else 0f
    val first = floor((a - 0.14f) / 0.13f).toInt()
    val sides = (first - 1..first).maxOf { k ->
        if (k < 0) return@maxOf 0f
        val start = 0.14f + 0.13f * k
        val t = (a - start) / 0.16f
        if (t !in 0f..1f) return@maxOf 0f
        val reach = 0.85f * halfWidth(shape, start + 0.16f, if (b < 0) -1f else 1f) * t
        1 - smoothStep(0.006f, 0.016f, abs(abs(b) - reach))
    }
    return maxOf(mid, sides * 0.8f)
}

private fun leafPixel(key: LeafKey, a: Float, b: Float): Color {
    val base = toneColor(key.tone, key.darkTheme, key.depth)
    val other = toneColor(key.tone + 2, key.darkTheme, key.depth)
    val shape = key.shape
    val reach = if (shape == LeafShape.MAPLE) hypot(a - MAPLE_NODE, b) / 0.7f else abs(b) / maxOf(halfWidth(shape, a.coerceIn(0.02f, 0.98f), 1f), 0.01f)
    val edge = reach.coerceIn(0f, 1.2f)
    val fold = if (b > 0) 0.94f else 1.03f
    val lit = (1.08f - 0.2f * edge * edge) * if (key.back) 2f - fold else fold
    val vein = veinAt(shape, a, b)
    var c = base
    if (key.back) {
        c = lerp(c, BackTan, 0.38f)
    } else {
        val mottle = 0.5f + 0.5f * sin(a * 17f + key.tone * 1.7f) * sin(b * 21f - a * 9f + shape.ordinal)
        c = lerp(c, other, 0.35f * mottle * smoothStep(0.1f, 0.9f, a))
        c = lerp(c, BrownTip, smoothStep(0.8f, 1.05f, a) * 0.35f)
    }
    val veinDark = 1 - (if (key.back) 0.4f else 0.28f) * vein
    val k = lit * veinDark * if (key.back) 1.06f else 1f
    return Color((c.red * k).coerceIn(0f, 1f), (c.green * k).coerceIn(0f, 1f), (c.blue * k).coerceIn(0f, 1f))
}

private fun Color.packed(alpha: Float): Int =
    ((alpha * 255).roundToInt() shl 24) or ((red * 255).roundToInt() shl 16) or ((green * 255).roundToInt() shl 8) or (blue * 255).roundToInt()

internal fun bakeLeafPixels(key: LeafKey): IntArray {
    val (w, h) = leafSpriteSize(key.depth)
    val res = key.depth.resolution
    val pixels = IntArray(w * h)
    val samples = SUPERSAMPLE * SUPERSAMPLE
    for (py in 0 until h) {
        for (px in 0 until w) {
            var leaf = 0
            var stem = 0
            for (sy in 0 until SUPERSAMPLE) {
                for (sx in 0 until SUPERSAMPLE) {
                    val a = ((px + (sx + 0.5f) / SUPERSAMPLE) / res - BASE_X) / BODY_PX
                    val b = ((py + (sy + 0.5f) / SUPERSAMPLE) / res - CENTER_Y) / BODY_PX
                    if (leafHit(key.shape, a, b)) {
                        leaf++
                    } else if (stemHit(key.shape, a, b)) {
                        stem++
                    }
                }
            }
            if (leaf + stem == 0) continue
            val a = ((px + 0.5f) / res - BASE_X) / BODY_PX
            val b = ((py + 0.5f) / res - CENTER_Y) / BODY_PX
            val color = if (leaf >= stem) leafPixel(key, a, b) else StemColor
            pixels[py * w + px] = color.packed((leaf + stem).toFloat() / samples)
        }
    }
    repeat(key.depth.blurPasses) { blurPremultiplied(pixels, w, h) }
    return pixels
}

private fun blurPremultiplied(pixels: IntArray, w: Int, h: Int) {
    val channels = Array(4) { FloatArray(w * h) }
    for (i in pixels.indices) {
        val p = pixels[i]
        val alpha = (p ushr 24) / 255f
        channels[0][i] = alpha
        channels[1][i] = ((p shr 16) and 255) / 255f * alpha
        channels[2][i] = ((p shr 8) and 255) / 255f * alpha
        channels[3][i] = (p and 255) / 255f * alpha
    }
    val scratch = FloatArray(w * h)
    channels.forEach { channel ->
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0f
                for (dx in -1..1) sum += channel[y * w + (x + dx).coerceIn(0, w - 1)]
                scratch[y * w + x] = sum / 3
            }
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0f
                for (dy in -1..1) sum += scratch[(y + dy).coerceIn(0, h - 1) * w + x]
                channel[y * w + x] = sum / 3
            }
        }
    }
    for (i in pixels.indices) {
        val alpha = channels[0][i]
        if (alpha <= 0f) {
            pixels[i] = 0
            continue
        }
        val r = (channels[1][i] / alpha).coerceIn(0f, 1f)
        val g = (channels[2][i] / alpha).coerceIn(0f, 1f)
        val b = (channels[3][i] / alpha).coerceIn(0f, 1f)
        pixels[i] = Color(r, g, b).packed(alpha)
    }
}
