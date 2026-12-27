package app.fresence.card.sky

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

private const val WIDE_ARC_PEAK = 0.06f
private const val TALL_ARC_PEAK = 0.74f
private val SkyTextGap = 8.dp
private const val SUN_REACH = 0.85f
private const val MIN_ARC_TRAVEL = 0.4f

private class Depth(val share: Float, val width: Dp, val alpha: Float, val speed: Float, val length: Float)

private val RainDepths = listOf(
    Depth(0.7f, 0.5.dp, 0.26f, 0.62f, 0.09f),
    Depth(0.22f, 0.75.dp, 0.38f, 0.8f, 0.15f),
    Depth(0.08f, 1.dp, 0.5f, 1f, 0.24f),
)
private val HeavyRainShares = listOf(0.4f, 0.35f, 0.25f)
private const val DRIZZLE_TOP_INTENSITY = 0.3f
private const val MAX_DROPS = 140f

private const val FREEZING_SLOWDOWN = 1.7f
private const val FREEZING_THICKER = 1.2f
private const val FREEZING_SHORTER = 0.8f
private const val FREEZING_BRIGHTER = 1.45f
private const val GLINT_FROM_DEPTH = 1
private const val GLINT_RADIUS = 0.8f

internal class RainLook(val drops: Float, val width: Float, val length: Float, val alpha: Float, val fallMs: Float)

internal fun rainLook(intensity: Float, fine: Boolean, freezing: Boolean = false): RainLook {
    if (fine) {
        val d = (intensity / DRIZZLE_TOP_INTENSITY).coerceIn(0f, 1f)
        return RainLook(lerp(170f, 110f, d), lerp(0.55f, 0.85f, d), lerp(0.18f, 0.34f, d), lerp(0.5f, 1f, d), lerp(2000f, 1300f, d))
    }
    val bold = lerp(0.55f, 1.4f, intensity)
    val rain = RainLook(lerp(18f, MAX_DROPS, intensity), lerp(0.7f, 1.3f, intensity), bold, bold, lerp(900f, 360f, intensity))
    if (!freezing) return rain
    return RainLook(rain.drops, rain.width * FREEZING_THICKER, rain.length * FREEZING_SHORTER, rain.alpha * FREEZING_BRIGHTER, rain.fallMs * FREEZING_SLOWDOWN)
}
private val SnowDepths = listOf(
    Depth(0.5f, 1.4.dp, 0.45f, 0.5f, 0f),
    Depth(0.32f, 2.6.dp, 0.75f, 0.75f, 0f),
    Depth(0.18f, 4.6.dp, 0.9f, 1f, 0f),
)
private val LightSnowShares = listOf(0.62f, 0.3f, 0.08f)
private val HeavySnowShares = listOf(0.36f, 0.38f, 0.26f)
private const val SNOW_VEIL_FROM = 0.35f
private const val SNOW_VEIL_ALPHA = 0.5f

private class SnowLook(val flakes: Float, val size: Float, val alpha: Float, val fallMs: Float)

private fun snowLook(intensity: Float) = SnowLook(
    lerp(14f, 100f, intensity),
    lerp(0.75f, 1.45f, intensity),
    lerp(0.75f, 1.1f, intensity),
    lerp(5000f, 2800f, intensity),
)

private fun snowVeil(intensity: Float): Float = ((intensity - SNOW_VEIL_FROM) / (1 - SNOW_VEIL_FROM)).coerceIn(0f, 1f) * SNOW_VEIL_ALPHA

private val WetFlakeShares = listOf(0.5f, 0.32f, 0.18f)
private const val WET_FLAKE_STRETCH = 1.5f
private const val WET_FLAKE_SWAY = 0.25f

internal class SleetLook(val streakShare: Float, val flakes: Float, val size: Float, val alpha: Float, val fallMs: Float)

internal fun sleetLook(intensity: Float, snowShare: Float): SleetLook {
    val snow = snowLook(intensity)
    return SleetLook(
        streakShare = 1 - snowShare,
        flakes = lerp(12f, 90f, intensity) * snowShare,
        size = snow.size * 1.2f,
        alpha = snow.alpha,
        fallMs = lerp(1900f, 1100f, intensity),
    )
}
private const val BOLT_SHARE = 0.6f
private const val BOLT_STEPS = 14
private const val REAL_STAR_COUNT = 28
private const val FLASH_TAIL_MS = 700f
private val FlashPulses = listOf(0f to 1f, 150f to 0.55f, 330f to 0.8f)

private class Fall(val top: Float, val span: ClosedFloatingPointRange<Float>?, val alpha: Float = 1f, val tapered: Boolean = false) {
    fun weightAt(fraction: Float): Float = if (tapered) smoothStep(0f, 1f, fraction / SPAN_TAPER) * smoothStep(0f, 1f, (1 - fraction) / SPAN_TAPER) else 1f
}

private const val SPAN_TAPER = 0.4f
private const val SHAFT_WIDTH_SCALE = 1.5f
private const val SHAFT_FADE_IN = 0.3f
private const val SHAFT_PROFILE_STOPS = 10

private fun Fall?.shown(fraction: Float): Float = (this?.alpha ?: 1f) * (this?.weightAt(fraction) ?: 1f)

internal fun smoothStep(e0: Float, e1: Float, x: Float): Float {
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

private const val LONG_SHARE = 0.7f
private const val CALM_ALPHA = 0.25f
private val CalmFeather = 12.dp
private val LeafReach = 14.dp
private val LeafFeather = 20.dp
private const val FOG_BANDS = 3
private const val HAZE_LOOK_GAMMA = 0.6f
private const val MIST_PAD = 0.06f
private const val MIST_PEAK = 1.1f
private const val MIST_FLOOR = 0.55f
private const val MIST_DRIFT = 0.05f
private const val MIST_DRIFT_MS = 6000f
private const val MIST_VEIL_PEAK = 1.2f
private const val SUN_HAZE_DIM = 0.97f
private const val BLOOM_HAZE_DIM = 0.5f
private const val BLOOM_HAZE_GROWTH = 0.25f
private const val MOON_HAZE_DIM = 0.7f
private const val HALO_HAZE_DIM = 0.4f
private const val HALO_HAZE_GROWTH = 0.4f
private const val STAR_HAZE_DIM = 1.4f
private const val RAINBOW_WIDTH = 0.22f
private const val RAINBOW_TOP = 0.16f
private const val STRIKES_PER_LOOP = 12
private const val DECK_COLUMNS = 12
private const val SHOWER_SPAN = 0.7f
private const val BURST_FLOOR = 0.2f
private const val SHOWER_BOOST = 2.2f
private const val AHEAD_SHARE = 0.3f
private const val AHEAD_ALPHA = 0.75f
private const val AHEAD_START = 0.1f
private const val TOP_SPREAD = 0.4f
private const val TOP_SPREAD_BIAS = 0.6f
private const val EMERGE_SPAN = 0.3f
private const val HAZE_PATCHES = 6
private const val HAZE_PEAK = 0.4f
private const val HAZE_GROUND = 0.4f
private const val HAZE_FILL = 0.6f

private fun calmWeight(rects: List<Rect>, feather: Float, at: Offset, floor: Float = CALM_ALPHA, reach: Float = 0f): Float {
    if (rects.isEmpty()) return 1f
    val outside = rects.minOf { r ->
        val dx = maxOf(r.left - at.x, 0f, at.x - r.right)
        val dy = maxOf(r.top - at.y, 0f, at.y - r.bottom)
        maxOf(dx, dy)
    }
    return floor + (1 - floor) * ((outside - reach) / feather).coerceIn(0f, 1f)
}

internal fun hash(n: Int): Float {
    val v = sin(n * 12.9898) * 43758.5453
    return (v - floor(v)).toFloat()
}

private fun strikeAtMs(strike: Int): Long = ((strike + 0.1f + 0.5f * hash(strike + 70)) * SKY_LOOP_MS / STRIKES_PER_LOOP).toLong()

private fun boltStrike(strike: Int): Boolean = hash(strike + 90) < BOLT_SHARE

private fun wave(t: Long, halfPeriodMs: Float): Float = sin(PI * t / halfPeriodMs).toFloat()

private fun easeInOutQuad(p: Float): Float = if (p < 0.5f) 2 * p * p else 1 - (-2 * p + 2) * (-2 * p + 2) / 2

private fun pingPong(t: Long, legMs: Float): Float {
    val p = (t % (2 * legMs)) / legMs
    return if (p < 1) easeInOutQuad(p) else 1 - easeInOutQuad(p - 1)
}

private fun driftSpawnRange(travel: Float, width: Float): ClosedFloatingPointRange<Float> = if (travel >= 0) -abs(travel)..width else 0f..width + abs(travel)

private fun ClosedFloatingPointRange<Float>.at(fraction: Float): Float = start + fraction * (endInclusive - start)

internal class LastBrush {
    private var key: Any? = null
    private var brush: Brush? = null

    inline fun of(key: Any, make: () -> Brush): Brush = brush?.takeIf { key == this.key } ?: make().also {
        this.key = key
        brush = it
    }
}

private class DropBrushes {
    private var frame: Any? = null
    private val brushes = HashMap<Int, Brush>()

    fun of(frame: Any, seed: Int, make: () -> Brush): Brush {
        if (frame != this.frame) {
            brushes.clear()
            this.frame = frame
        }
        return brushes.getOrPut(seed, make)
    }
}

private fun softDisc(color: Color, center: Offset, radius: Float, mid: Float = 0.4f): Brush =
    Brush.radialGradient(0f to color, mid to color.copy(alpha = color.alpha * 0.45f), 1f to Color.Transparent, center = center, radius = radius)

internal class SkyPainter(
    val scene: SkyScene,
    private val wide: Boolean,
    private val textShare: Float,
    private val leafSprites: LeafSprites = LeafSprites(),
    seed: Int = 0,
) {
    private val moonPath = Path()
    private val boltPath = Path()
    private val dusk = DuskPainter(scene.twilight)
    private val mistBrush = LastBrush()
    private val rainbowBrush = LastBrush()
    private val rainBrushes = DropBrushes()
    private val snowBrushes = DropBrushes()
    private val wetBrushes = DropBrushes()
    private val pelletBrushes = DropBrushes()
    private val hazeBrushes = DropBrushes()
    private val hazeMask = LastBrush()
    private val heatCache = HeatCache()
    private val leaves = leafSpecs(scene, seed)
    private val banks = bankDeck(scene.condition, scene.cloudPct, scene.cloudLowPct)?.let { deck ->
        deckHeaviness(scene.condition, scene.intensity, scene.lowCloud)?.let(deck::withHeavy) ?: deck
    }
    private val hazeLook = scene.haze.pow(HAZE_LOOK_GAMMA)
    private val wind = SkyWind(scene, banks)
    private val windCalm: DrawScope.(Offset) -> Float = { calmAt(it) }
    private val tear = cloudTear(scene.windKmph, scene.windTilt >= 0)

    private fun phase(t: Long): Float = (t % SKY_LOOP_MS).toFloat() / SKY_LOOP_MS

    private fun loopsOf(travel: Double): Float = (travel.mod(SKY_LOOP_MS.toDouble()) / SKY_LOOP_MS).toFloat()

    private val DrawScope.sceneStart: Float get() = if (wide) size.width * textShare else 0f

    private val DrawScope.clearsText: Boolean get() = sceneStart > 0f

    private fun DrawScope.bodyFor(share: Float, reachShare: Float): Float {
        val body = size.minDimension * share
        if (!clearsText) return body
        val zone = size.width - sceneStart - 2 * SkyTextGap.toPx()
        return minOf(body, zone / (reachShare + 0.5f + MIN_ARC_TRAVEL)).coerceAtLeast(0f)
    }

    // restMargin is how much of the body sinks below the tile at the ends of its arc,
    // as a fraction of its own size.
    private fun DrawScope.arcTopLeft(progress: Float, body: Float, restMargin: Float, reach: Float = body / 2): Offset {
        val gap = SkyTextGap.toPx()
        val right = if (clearsText) size.width - body - gap else size.width - body / 2
        val left = (if (clearsText) sceneStart + gap + reach - body / 2 else sceneStart - body / 2).coerceAtMost(right)
        val restY = size.height - (1 - restMargin) * body
        val peakY = size.height * if (wide) WIDE_ARC_PEAK else TALL_ARC_PEAK
        return Offset(left + progress * (right - left), restY - (restY - peakY) * sin(progress * PI).toFloat())
    }

    fun DrawScope.drawTone(colors: SkyColors) {
        drawRect(colors.toneWash)
        if (scene.twilight.active) with(dusk) { drawSkyBands(colors.darkTheme) }
    }

    fun DrawScope.drawDuskGlare(colors: SkyColors) {
        val side = bodyFor(0.24f, SUN_REACH)
        val sunX = arcTopLeft(scene.sunProgress, side, 0.32f, reach = side * SUN_REACH).x + side / 2
        with(dusk) { drawGlare(colors.darkTheme, sunX, sceneStart) }
    }

    fun DrawScope.drawClear(colors: SkyColors, t: Long) {
        if (scene.twilight.sunUp > 0f) drawSun(colors, scene.twilight.sunUp)
        if (!scene.isDay) {
            drawStars(colors, t)
            drawMoon(colors)
        }
    }

    private fun DrawScope.drawSun(colors: SkyColors, presence: Float) {
        val side = bodyFor(0.24f, SUN_REACH)
        if (side <= 0f) return
        val center = arcTopLeft(scene.sunProgress, side, 0.32f, reach = side * SUN_REACH) + Offset(side / 2, side / 2)
        val heat = maxOf(scene.hazeLevel, scene.twilight.sunWarmth)
        val warm = lerp(colors.sun, colors.hotTone.copy(alpha = colors.sun.alpha), lerp(0.25f, 0.7f, heat))
        val dim = (1 - SUN_HAZE_DIM * hazeLook) * presence
        val bloom = side * lerp(2.2f, 3.2f, heat) * (1 + BLOOM_HAZE_GROWTH * hazeLook)
        drawCircle(softDisc(warm.copy(alpha = lerp(0.22f, 0.34f, heat) * (1 - BLOOM_HAZE_DIM * hazeLook) * presence), center, bloom, 0.3f), bloom, center)
        val glare = side * 0.95f
        drawCircle(softDisc(colors.sun.copy(alpha = 0.75f * dim), center, glare, 0.35f), glare, center)
        val core = side * 0.32f
        drawCircle(softDisc(Color.White.copy(alpha = colors.sun.alpha * dim), center, core, 0.7f), core, center)
    }

    private fun DrawScope.drawMoon(colors: SkyColors) {
        val side = bodyFor(0.2f, 0.5f)
        if (side <= 0f) return
        val topLeft = arcTopLeft(scene.nightProgress, side, 0.5f)
        val r = side / 2
        val center = topLeft + Offset(r, r)
        val dim = (1 - MOON_HAZE_DIM * hazeLook) * scene.twilight.moonIn
        val halo = side * (1.2f + 0.8f * scene.moonIllum) * (1 + HALO_HAZE_GROWTH * hazeLook)
        val haloAlpha = (0.26f + 0.12f * scene.moonIllum) * (1 - HALO_HAZE_DIM * hazeLook) * scene.twilight.moonIn
        drawCircle(softDisc(colors.moon.copy(alpha = haloAlpha), center, halo, 0.25f), halo, center)
        drawCircle(colors.earthshine, r, center, alpha = dim)
        val litSide = if (scene.waxing) 1 else -1
        val bulge = if (scene.moonIllum < 0.5f) litSide else -litSide
        val terminatorRx = abs(1 - 2 * scene.moonIllum) * r
        moonPath.reset()
        moonPath.moveTo(center.x, topLeft.y)
        moonPath.arcTo(Rect(topLeft, Size(side, side)), -90f, 180f * litSide, false)
        moonPath.arcTo(Rect(center.x - terminatorRx, topLeft.y, center.x + terminatorRx, topLeft.y + side), 90f, -180f * bulge, false)
        moonPath.close()
        val limb = center + Offset(litSide * r * 0.35f, -r * 0.2f)
        drawPath(moonPath, Brush.radialGradient(listOf(colors.moon, colors.moon.copy(alpha = colors.moon.alpha * 0.85f)), limb, r * 1.4f), alpha = dim)
    }

    private fun DrawScope.drawStars(colors: SkyColors, t: Long) {
        val dim = (1 - STAR_HAZE_DIM * hazeLook).coerceAtLeast(0f) * scene.twilight.nightIn
        if (dim == 0f) return
        repeat(REAL_STAR_COUNT) { i ->
            val radius = (0.5f + 0.6f * hash(i + 5) * hash(i + 8)).dp.toPx()
            val twinkleMs = loopMs(2 * (1600 + hash(i) * 2600)) / 2
            val at = Offset(sceneStart + hash(i + 21) * (size.width - sceneStart), hash(i + 11) * size.height * 0.5f)
            drawCircle(colors.star, radius, at, alpha = (0.15f + 0.5f * hash(i + 2)) * (0.8f + 0.2f * pingPong(t, twinkleMs)) * dim)
        }
    }

    // Stands opposite the sun, so it leans away from where the sun is on its arc.
    fun DrawScope.drawRainbow(colors: SkyColors) {
        val sceneWidth = size.width - sceneStart
        val center = Offset(sceneStart + sceneWidth * if (scene.dayProgress > 0.5f) 0.4f else 0.6f, size.height * 1.05f)
        val radius = center.y - size.height * RAINBOW_TOP
        val brush = rainbowBrush.of(Triple(colors.rainbow, center, radius)) {
            val inner = 1 - RAINBOW_WIDTH
            val bands = colors.rainbow.reversed().mapIndexed { i, color -> inner + RAINBOW_WIDTH * (i + 0.5f) / colors.rainbow.size to color }
            val stops = listOf(0f to colors.rainbowInside.copy(alpha = 0f), inner - RAINBOW_WIDTH * 0.2f to colors.rainbowInside) + bands +
                (1f to colors.rainbow.first().copy(alpha = 0f))
            Brush.radialGradient(*stops.toTypedArray(), center = center, radius = radius)
        }
        drawCircle(brush, radius, center)
    }

    fun rainbowGroundFade(): Brush = Brush.verticalGradient(0.45f to Color.White, 1f to Color.White.copy(alpha = 0.1f))

    // Keeps the rainbow off the temperature: the sky tile centers it on a tall
    // tile and puts it in the left textShare column on a wide one.
    fun precipitationMask(): Brush = if (wide) {
        Brush.horizontalGradient(
            0f to Color.Transparent,
            textShare - 0.05f to Color.Transparent,
            textShare + 0.12f to Color.White,
        )
    } else {
        Brush.verticalGradient(0f to Color.White, 0.3f to Color.Transparent, 0.8f to Color.Transparent, 1f to Color.White)
    }

    private fun DrawScope.calmOfText(rects: List<Rect> = textBlocks()): (Offset) -> Float {
        val feather = CalmFeather.toPx()
        return { at -> calmWeight(rects, feather, at) }
    }

    private fun DrawScope.cellTextBlocks(): List<Rect> = listOf(
        Rect(0f, 0f, size.width * 0.65f, size.height * 0.4f),
        Rect(0f, size.height * 0.8f, size.width * 0.5f, size.height),
    )

    fun DrawScope.drawFrost(colors: SkyColors) =
        paintRime(colors, scene.frostLevel, !scene.isDay, wide to textShare, calmOfText(if (wide) textBlocks() else cellTextBlocks()))

    fun DrawScope.drawDust(colors: SkyColors, t: Long) = paintDust(colors, !scene.isDay, t, sceneStart, calmOfText())

    private fun DrawScope.drawHeat(colors: SkyColors, t: Long) = paintHeat(colors, scene.hazeLevel, !scene.isDay, t, heatCache, calmOfText())

    fun DrawScope.drawLeaves(colors: SkyColors, travel: SkyTravel) {
        val rects = if (wide) textBlocks() else cellTextBlocks()
        val reach = LeafReach.toPx()
        val feather = LeafFeather.toPx()
        drawLeafFall(leaves, leafSprites, colors.darkTheme, scene.isDay, travel.leaves, travel.blown, travel.lean) { at ->
            calmWeight(rects, feather, at, floor = 0f, reach = reach)
        }
    }

    fun DrawScope.drawFog(colors: SkyColors, t: Long) {
        val bandSize = Size(size.width * 1.3f, size.height * 0.4f)
        val fogAlpha = hazeLook
        repeat(FOG_BANDS) { i ->
            val x = -size.width * 0.15f + size.width * 0.1f * wave(t, loopMs(2 * (5200f + i * 900)) / 2)
            drawRoundRect(colors.fog, Offset(x, size.height * (0.08f + 0.28f * i)), bandSize, CornerRadius(bandSize.height / 2), alpha = fogAlpha)
        }
    }

    fun DrawScope.drawMist(colors: SkyColors, t: Long) {
        val pad = size.height * MIST_PAD
        val brush = mistBrush.of(Triple(colors.fog, size.height, hazeLook)) {
            val base = 4 * hazeLook * (1 - hazeLook) * MIST_VEIL_PEAK
            fun veilAt(y: Float) = colors.fog.let {
                it.copy(alpha = (it.alpha * (base + MIST_PEAK * hazeLook * (MIST_FLOOR + (1 - MIST_FLOOR) * y))).coerceIn(0f, 1f))
            }
            Brush.verticalGradient(0f to veilAt(-MIST_PAD), 1f to veilAt(1 + MIST_PAD), startY = -pad, endY = size.height + pad)
        }
        translate(0f, size.height * MIST_DRIFT * wave(t, loopMs(2 * MIST_DRIFT_MS) / 2)) {
            drawRect(brush, Offset(0f, -pad), Size(size.width, size.height + 2 * pad))
        }
    }

    private var falls: List<Fall> = emptyList()

    private val showerBoost: Float get() = if (banks?.cells != null) SHOWER_BOOST else 1f

    private val DrawScope.spread: Float get() = (0.5f + 0.5f * size.width / size.minDimension) * showerBoost

    private fun fallFrom(i: Int): Fall? = falls.takeIf { it.isNotEmpty() }?.let { it[i % it.size] }

    private var calm: List<Rect> = emptyList()

    private fun DrawScope.textBlocks(): List<Rect> = when {
        !wide -> emptyList()
        textShare >= LONG_SHARE -> listOf(
            Rect(0f, 0f, size.width * 0.3f, size.height),
            Rect(size.width * 0.62f, size.height * 0.45f, size.width, size.height),
        )
        else -> listOf(
            Rect(0f, 0f, size.width * textShare, size.height * 0.5f),
            Rect(0f, size.height * 0.78f, size.width * 0.6f, size.height),
        )
    }

    private fun DrawScope.calmAt(at: Offset): Float = calmWeight(calm, CalmFeather.toPx(), at)

    private fun DrawScope.clearOfText(head: Offset, tail: Offset): Float = minOf(calmAt(head), calmAt(tail))

    private fun DrawScope.bankFalls(banks: BankDeck, t: Long): List<Fall> {
        val top = banks.fallTop * size.height
        if (banks.cells == null) {
            return List(DECK_COLUMNS) { k -> Fall(top, k * size.width / DECK_COLUMNS..(k + 1) * size.width / DECK_COLUMNS) }
        }
        val ph = phase(t)
        val half = banks.cells.halfWidth * SHOWER_SPAN
        return (0..1).flatMap { k ->
            val x = showerCellX(banks, k, loopsOf(travelled.drift))
            val burst = BURST_FLOOR + (1 - BURST_FLOOR) * (0.5f + 0.5f * sin(2 * PI * (ph * (5 + 2 * k) + 0.3f * k)).toFloat())
            listOf(x, if (x > 0.5f) x - 1 else x + 1).map { c -> Fall(top, (c - half) * size.width..(c + half) * size.width, burst, tapered = true) }
        }
    }

    val wet: Boolean
        get() = banks != null && (scene.showsRain || scene.showsDrizzle || scene.showsSnow || scene.showsGrains || scene.showsHail || scene.showsSleet)

    private var ahead = false

    private var travelled = SkyTravel()

    private fun aheadOfClouds(seed: Int, nearest: Boolean): Boolean = nearest && hash(seed + 77) < AHEAD_SHARE

    private fun DrawScope.topOf(from: Fall?, seed: Int, ahead: Boolean): Float {
        val top = from?.top ?: 0f
        return when {
            ahead -> -size.height * AHEAD_START
            from == null -> top
            else -> (top + (hash(seed + 57) - TOP_SPREAD_BIAS) * TOP_SPREAD * size.height).coerceAtLeast(0f)
        }
    }

    fun DrawScope.drawPrecipitationAhead(colors: SkyColors, t: Long, travel: SkyTravel) {
        ahead = true
        travelled = travel
        drawFalls(colors, t)
        ahead = false
    }

    fun DrawScope.drawPrecipitation(colors: SkyColors, t: Long, travel: SkyTravel = SkyTravel().at(t, scene)) {
        travelled = travel
        drawFalls(colors, t)
        if (scene.gusts != null) drawWind(colors, t)
        if (scene.showsHaze) drawHeat(colors, t)
        if (scene.showsLeaves) drawLeaves(colors, travel)
    }

    private fun DrawScope.drawFalls(colors: SkyColors, t: Long) {
        val deck = banks
        if (deck == null || !wet) return
        falls = bankFalls(deck, t)
        calm = textBlocks()
        if (!ahead) {
            if (scene.showsSnow) drawRect(colors.fog, alpha = snowVeil(scene.intensity))
            drawUnderHaze(colors, deck)
            if (scene.showsRain || scene.showsDrizzle) {
                drawShafts(
                    if (scene.showsFreezing) {
                        colors.freezing
                    } else if (scene.showsRain) {
                        colors.rain
                    } else {
                        colors.drizzle
                    },
                )
            }
        }
        if (scene.showsFreezing) {
            drawRain(colors.freezing, t, fine = false, glint = colors.glint)
        } else if (scene.showsRain) {
            drawRain(colors.rain, t, fine = false)
        }
        if (scene.showsSleet) drawSleet(colors, t)
        if (scene.showsDrizzle) drawRain(colors.drizzle, t, fine = true)
        if (scene.showsSnow) drawSnow(colors, t)
        if (scene.showsGrains) drawPellets(colors.snow, t, hail = false)
        if (scene.showsHail) drawPellets(colors.hail, t, hail = true)
        falls = emptyList()
        calm = emptyList()
    }

    private fun DrawScope.drawWind(colors: SkyColors, t: Long) {
        calm = textBlocks()
        val sheet = when {
            scene.showsRain -> colors.rain
            scene.showsDrizzle -> colors.drizzle
            scene.showsSnow -> colors.snow
            else -> null
        }
        with(wind) { draw(t, sheet, windCalm) }
        calm = emptyList()
    }

    fun cloudsBaked(sprites: CloudSprites, size: Size): Boolean {
        val deck = banks ?: return true
        return bankLayers(deck, wet).map { sprites.get(sprites.key(it, size, tear)) != null }.all { it }
    }

    fun DrawScope.drawClouds(sprites: CloudSprites, colors: SkyColors, travel: SkyTravel) {
        val deck = banks ?: return
        drawSpriteBanks(sprites, deck, travel.deck, colors, tear, scene.twilight, wet)
    }

    private fun DrawScope.drawUnderHaze(colors: SkyColors, deck: BankDeck) {
        val color = colors.bankTone(near = false, lit = false, heavy = deck.heavy, night = scene.twilight.cloudNight)
        val deckTop = deck.fallTop * size.height
        val pad = size.width * 0.3f
        val span = size.width + 2 * pad
        val drift = loopsOf(travelled.drift) * span
        val lean = scene.windTilt * 0.7f
        val peak = deck.near.fadeEnd.coerceIn(0.3f, 0.8f)
        fun veilAt(y: Float): Float {
            val u = (y / size.height).coerceIn(0f, 1f)
            return HAZE_PEAK * if (u < peak) u / peak else 1 - (1 - HAZE_GROUND) * (u - peak) / (1 - peak)
        }
        val veil = hazeMask.of(listOf(size, peak, color)) {
            Brush.verticalGradient(
                0f to color.copy(alpha = 0f),
                peak to color.copy(alpha = color.alpha * HAZE_FILL * HAZE_PEAK),
                1f to color.copy(alpha = color.alpha * HAZE_FILL * HAZE_PEAK * HAZE_GROUND),
                startY = 0f,
                endY = size.height,
            )
        }
        drawRect(veil)
        repeat(HAZE_PATCHES) { i ->
            val x = ((hash(i + 200) * span + drift) % span + span) % span - pad
            val half = size.width * (0.18f + 0.2f * hash(i + 210))
            val top = deckTop - size.height * (0.08f + 0.25f * hash(i + 220))
            val length = size.height * 1.4f - top
            val center = Offset(x, top + length / 2)
            val blob = hazeBrushes.of(color, i) {
                val strength = color.alpha * (0.3f + 0.4f * hash(i + 230))
                Brush.radialGradient(
                    0f to color.copy(alpha = strength),
                    0.5f to color.copy(alpha = strength * 0.7f),
                    1f to Color.Transparent,
                    center = Offset.Zero,
                    radius = 1f,
                )
            }
            rotate(-lean, center) {
                translate(center.x, center.y) {
                    scale(half, length / 2, Offset.Zero) { drawCircle(blob, 1f, Offset.Zero, alpha = veilAt(center.y)) }
                }
            }
        }
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun DrawScope.drawShafts(color: Color) {
        val shafts = falls.filter { it.span != null && showerBoost > 1f }
        if (shafts.isEmpty()) return
        val top = shafts.minOf { it.top }
        drawIntoCanvas { it.saveLayer(Rect(0f, top, size.width, size.height), Paint()) }
        shafts.forEach { fall ->
            val span = fall.span!!
            val middle = (span.start + span.endInclusive) / 2
            val half = (span.endInclusive - span.start) / 2 * SHAFT_WIDTH_SCALE
            val profile = Array(SHAFT_PROFILE_STOPS + 1) { i ->
                val u = i / SHAFT_PROFILE_STOPS.toFloat()
                u to color.copy(alpha = color.alpha * sin(PI * u).pow(2).toFloat())
            }
            drawRect(
                Brush.horizontalGradient(*profile, startX = middle - half, endX = middle + half),
                Offset(middle - half, top),
                Size(2 * half, size.height - top),
                alpha = lerp(0.1f, 0.24f, scene.intensity) * fall.alpha,
            )
        }
        val rise = Array(5) { i -> i / 4f to Color.Black.copy(alpha = smoothStep(0f, 1f, i / 4f)) }
        drawRect(
            Brush.verticalGradient(*rise, startY = top, endY = top + SHAFT_FADE_IN * size.height),
            Offset(0f, top),
            Size(size.width, size.height - top),
            blendMode = BlendMode.DstIn,
        )
        drawIntoCanvas { it.restore() }
    }

    private fun leanAt(tiltDeg: Float, t: Long = 0, widestSurge: Boolean = false): Float {
        val gusts = scene.gusts ?: return tan(tiltDeg * PI / 180).toFloat()
        return tan(gustTilt(tiltDeg, if (widestSurge) gusts.ratio else gusts.factor(t)) * PI / 180).toFloat()
    }

    private fun DrawScope.emerge(y: Float, top: Float): Float = if (ahead) AHEAD_ALPHA else ((y - top) / (size.height * EMERGE_SPAN)).coerceIn(0f, 1f)

    private fun DrawScope.drawRain(color: Color, t: Long, fine: Boolean, glint: Color? = null, countScale: Float = 1f) {
        val slope = tan(scene.windTilt * PI / 180).toFloat()
        val live = leanAt(scene.windTilt, t)
        val widest = leanAt(scene.windTilt, widestSurge = true)
        val look = rainLook(scene.intensity, fine, freezing = glint != null)
        val total = look.drops * spread * countScale
        val frame = listOf(color, size, slope, fine)
        RainDepths.forEachIndexed { d, depth ->
            val width = depth.width.toPx() * look.width
            val share = if (fine) depth.share else lerp(depth.share, HeavyRainShares[d], scene.intensity)
            repeat((total * share).roundToInt()) { k ->
                val seed = d * 1000 + k
                val front = aheadOfClouds(seed, d == RainDepths.lastIndex)
                if (front != ahead) return@repeat
                val from = fallFrom(seed)
                val top = topOf(from, seed, front)
                val fallMs = loopMs(look.fallMs / depth.speed * (0.85f + 0.3f * hash(seed + 9)))
                val length = size.height * depth.length * look.length * (0.8f + 0.4f * hash(seed))
                val fall = size.height - top + length
                val progress = ((t + hash(seed + 31) * fallMs) % fallMs) / fallMs
                val spawn = from?.span ?: driftSpawnRange(fall * widest, size.width)
                val head = Offset(spawn.at(hash(seed + 3)) + fall * live * progress, top + fall * progress)
                val tail = Offset(-length * slope, -length)
                val brush = rainBrushes.of(frame, seed) { Brush.linearGradient(listOf(Color.Transparent, color), tail, Offset.Zero) }
                val visible = emerge(head.y, top) * clearOfText(head, head + tail) * from.shown(hash(seed + 3))
                translate(head.x, head.y) {
                    drawLine(
                        brush,
                        Offset(-length * live, -length),
                        Offset.Zero,
                        width,
                        StrokeCap.Round,
                        alpha = (depth.alpha * look.alpha).coerceAtMost(1f) * visible,
                    )
                    if (glint != null && d >= GLINT_FROM_DEPTH) {
                        drawCircle(glint, width * GLINT_RADIUS, Offset.Zero, alpha = depth.alpha * 2f * visible)
                    }
                }
            }
        }
    }

    private fun DrawScope.drawSnow(colors: SkyColors, t: Long) {
        val live = leanAt(scene.windTilt * 0.6f, t)
        val widest = leanAt(scene.windTilt * 0.6f, widestSurge = true)
        val swirl = scene.gusts?.pulse(t) ?: 0f
        val look = snowLook(scene.intensity)
        val total = (look.flakes * spread).roundToInt()
        val frame = listOf(colors.snow, size, look.size)
        SnowDepths.forEachIndexed { d, depth ->
            repeat((total * lerp(LightSnowShares[d], HeavySnowShares[d], scene.intensity)).roundToInt()) { k ->
                val seed = d * 1000 + k
                val front = aheadOfClouds(seed, d == 2)
                if (front != ahead) return@repeat
                val from = fallFrom(seed)
                val top = topOf(from, seed, front)
                val flake = depth.width.toPx() * look.size * (0.75f + 0.5f * hash(seed + 6))
                val fallMs = loopMs(look.fallMs / depth.speed * (0.85f + 0.3f * hash(seed + 13)))
                val fall = size.height - top + 2 * flake
                val y = top - flake + fall * (((t + hash(seed + 31) * fallMs) % fallMs) / fallMs)
                val baseX = (from?.span ?: driftSpawnRange(fall * widest, size.width)).at(hash(seed + 4))
                val sway = flake * (1.5f + 2f * hash(seed + 7)) * wave(t + (hash(seed + 17) * 4000).toLong(), loopMs(2 * (2200 + hash(seed + 17) * 1800)) / 2)
                val whirl = swirl * flake * SNOW_SWIRL_WIDTHS * wave(t + (hash(seed + 19) * 700).toLong(), SNOW_SWIRL_HALF_PERIOD_MS)
                val center = Offset(baseX + (y - top + flake) * live + sway + whirl, y)
                val alpha = (depth.alpha * look.alpha).coerceAtMost(1f) * emerge(center.y, top) * calmAt(center) * from.shown(hash(seed + 4))
                if (d == 0) {
                    drawCircle(colors.snow, flake / 2, center, alpha = alpha)
                } else {
                    val r = flake * if (d == 2) 0.85f else 0.65f
                    val brush = snowBrushes.of(frame, seed) { softDisc(colors.snow, Offset.Zero, r, if (d == 2) 0.35f else 0.55f) }
                    translate(center.x, center.y) { drawCircle(brush, r, Offset.Zero, alpha = alpha) }
                }
            }
        }
    }

    private fun DrawScope.drawSleet(colors: SkyColors, t: Long) {
        val look = sleetLook(scene.intensity, scene.snowShare)
        drawRain(colors.rain, t, fine = false, countScale = look.streakShare)
        val slope = tan(scene.windTilt * 0.8f * PI / 180).toFloat()
        val total = (look.flakes * spread).roundToInt()
        val frame = listOf(colors.sleet, size, look.size)
        SnowDepths.forEachIndexed { d, depth ->
            repeat((total * WetFlakeShares[d]).roundToInt()) { k ->
                val seed = d * 1000 + k
                val front = aheadOfClouds(seed, d == 2)
                if (front != ahead) return@repeat
                val from = fallFrom(seed)
                val top = topOf(from, seed, front)
                val flake = depth.width.toPx() * look.size * (0.75f + 0.5f * hash(seed + 6))
                val fallMs = loopMs(look.fallMs / depth.speed * (0.85f + 0.3f * hash(seed + 13)))
                val fall = size.height - top + 2 * flake * WET_FLAKE_STRETCH
                val y = top - flake + fall * (((t + hash(seed + 31) * fallMs) % fallMs) / fallMs)
                val baseX = (from?.span ?: driftSpawnRange(fall * slope, size.width)).at(hash(seed + 4))
                val swayHalfPeriod = loopMs(2 * (2200 + hash(seed + 17) * 1800)) / 2
                val sway = WET_FLAKE_SWAY * flake * (1.5f + 2f * hash(seed + 7)) * wave(t + (hash(seed + 17) * 4000).toLong(), swayHalfPeriod)
                val center = Offset(baseX + (y - top + flake) * slope + sway, y)
                val alpha = (depth.alpha * look.alpha).coerceAtMost(1f) * emerge(center.y, top) * calmAt(center) * from.shown(hash(seed + 4))
                if (d == 0) {
                    drawCircle(colors.sleet, flake / 2, center, alpha = alpha)
                } else {
                    val r = flake * if (d == 2) 0.85f else 0.65f
                    val brush = wetBrushes.of(frame, seed) { softDisc(colors.sleet, Offset.Zero, r, if (d == 2) 0.45f else 0.6f) }
                    translate(center.x, center.y) { scale(1f, WET_FLAKE_STRETCH, Offset.Zero) { drawCircle(brush, r, Offset.Zero, alpha = alpha) } }
                }
            }
        }
    }

    private fun DrawScope.drawPellets(color: Color, t: Long, hail: Boolean) {
        val count = ((if (hail) 26 else 40) * spread).roundToInt()
        val frame = listOf(color, size, hail)
        repeat(count) { i ->
            val near = hash(i + 41)
            val front = aheadOfClouds(i, near > 0.7f)
            if (front != ahead) return@repeat
            val from = fallFrom(i)
            val top = topOf(from, i, front)
            val radius = (if (hail) 1.1f + 1.2f * near else 0.6f + 0.6f * near).dp.toPx()
            val fallMs = loopMs((if (hail) 520f else 1100f) * (1.3f - 0.5f * near))
            val streak = radius * if (hail) 5f else 2.5f
            val fall = size.height - top + streak
            val progress = ((t + hash(i + 31) * fallMs) % fallMs) / fallMs
            val x = (from?.span)?.at(hash(i + 3)) ?: (hash(i + 3) * size.width)
            val head = Offset(x, top + fall * progress)
            val alpha = (0.45f + 0.5f * near) * emerge(head.y, top) * calmAt(head) * from.shown(hash(i + 3))
            val tail = Offset(0f, -streak)
            val brush = pelletBrushes.of(frame, i) { Brush.linearGradient(listOf(Color.Transparent, color), tail, Offset.Zero) }
            translate(head.x, head.y) {
                drawLine(brush, tail, Offset.Zero, radius, StrokeCap.Round, alpha = alpha * 0.6f)
                drawCircle(color, radius / 2 + if (hail) radius * 0.3f else 0f, Offset.Zero, alpha = alpha)
            }
        }
    }

    private fun DrawScope.strikeX(strike: Int): Float = size.width * when {
        !wide -> 0.15f..0.85f
        textShare >= LONG_SHARE -> 0.34f..0.58f
        else -> 0.64f..0.9f
    }.at(hash(strike + 60))

    fun DrawScope.drawFlash(colors: SkyColors, t: Long) {
        val slot = SKY_LOOP_MS.toFloat() / STRIKES_PER_LOOP
        val at = t % SKY_LOOP_MS
        val strike = (at / slot).toInt()
        val since = at - strikeAtMs(strike)
        if (since < 0 || since > FLASH_TAIL_MS) return
        val pulse = FlashPulses.maxOf { (start, peak) ->
            val x = since - start
            peak * when {
                x < 0 -> 0f
                x < 40 -> x / 40
                else -> exp(-(x - 40) / 110f)
            }
        }
        val x = strikeX(strike)
        val deckTop = (banks?.fallTop ?: 0f) * size.height
        val glowAt = Offset(x, deckTop * 0.7f)
        val glow = size.minDimension * 0.95f
        drawCircle(softDisc(colors.flash.copy(alpha = 0.7f), glowAt, glow, 0.3f), glow, glowAt, alpha = pulse)
        drawRect(colors.flash, alpha = pulse * 0.12f)
        if (boltStrike(strike) && since < FLASH_TAIL_MS * 0.6f) drawBolt(colors, strike, Offset(x, deckTop * 0.85f), pulse)
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun DrawScope.drawBolt(colors: SkyColors, strike: Int, top: Offset, alpha: Float) {
        val length = (size.height - top.y) * (0.75f + 0.25f * hash(strike + 3))
        val jitter = size.minDimension * 0.035f
        val drift = (hash(strike + 5) - 0.5f) * size.minDimension * 0.25f
        fun channel(from: Offset, steps: Int, stepY: Float, lean: Float, seed: Int): List<Offset> {
            val points = mutableListOf(from)
            repeat(steps) { i ->
                points +=
                    Offset(points.last().x + lean + (hash(seed + i) - 0.5f) * 2 * jitter, points.last().y + stepY * (0.7f + 0.6f * hash(seed + i + 50)))
            }
            return points
        }
        val stepY = length / BOLT_STEPS
        val main = channel(top, BOLT_STEPS, stepY, drift / BOLT_STEPS, strike * 97)
        val branches = (0..1).map { b ->
            val start = 3 + b * 3 + (hash(strike + b + 9) * 2).toInt()
            val side = if (hash(strike + b + 13) < 0.5f) -1 else 1
            channel(main[start], 4 + b, stepY * 0.9f, side * jitter * 0.7f, strike * 97 + 400 + b * 40)
        }
        fun stroke(points: List<Offset>, width: Float, a: Float) {
            boltPath.reset()
            boltPath.moveTo(points[0].x, points[0].y)
            points.drop(1).forEach { boltPath.lineTo(it.x, it.y) }
            drawPath(boltPath, colors.flash, a * alpha, Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val core = 1.6.dp.toPx()
        stroke(main, core * 8, 0.16f)
        stroke(main, core * 3, 0.45f)
        branches.forEach { stroke(it, core * 3, 0.1f) }
        branches.forEach { stroke(it, core * 0.7f, 0.65f) }
        stroke(main, core, 1f)
    }
}
