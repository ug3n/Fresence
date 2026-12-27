@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.sky

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.util.lerp
import fresence.content.v1.WeatherCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.lerp as lerpColor

internal data class BankLayer(
    val near: Boolean,
    val cell: Float,
    val thrTop: Float,
    val thrBottom: Float,
    val rampTop: Float,
    val rampBottom: Float,
    val fadeStart: Float,
    val fadeEnd: Float,
    val soft: Float,
    val alpha: Float,
    val seed: Float,
    val loopsPerUnit: Float,
    val rise: Float = -1f,
    val ragged: Boolean = false,
)

internal fun scudLayer(deck: BankDeck): BankLayer {
    val top = deck.fallTop
    return BankLayer(
        false, deck.near.cell * 0.5f, 0.6f, 0.6f, -0.2f, 1.2f, (top + 0.12f).coerceAtMost(0.9f), (top + 0.36f).coerceAtMost(1f),
        0.4f, 0.4f, deck.near.seed + 21f, 1.6f, rise = top - 0.02f, ragged = true,
    )
}

internal class BankDeck(val far: BankLayer, val near: BankLayer, val heavy: Float, val cells: ShowerCells? = null, val low: Float = 0f) {
    val layers get() = listOf(far, near)
    val fallTop: Float get() = near.fadeStart * 0.55f + near.fadeEnd * 0.45f

    fun withHeavy(heavy: Float) = BankDeck(far, near, heavy, cells, low)
}

private class SkyAnchor(val pct: Int, val far: BankLayer, val near: BankLayer)

private const val CLOUD_STEP_PCT = 5
private const val CLOUDY_HEAVY = 0.1f
private const val CLOUDY_HEAVY_FROM_PCT = 60
private const val LOW_CLOUD_HEAVY = 0.9f
private const val LOW_CLOUD_STRETCH = 0.35f
private val SkyFamily = setOf(
    WeatherCondition.WEATHER_CONDITION_CLEAR,
    WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR,
    WeatherCondition.WEATHER_CONDITION_PARTLY,
    WeatherCondition.WEATHER_CONDITION_CLOUDS,
)

private fun far(cell: Float, thrTop: Float, thrBottom: Float, fadeStart: Float, fadeEnd: Float, soft: Float, alpha: Float, seed: Float) =
    BankLayer(false, cell, thrTop, thrBottom, -0.1f, 0.9f, fadeStart, fadeEnd, soft, alpha, seed, 0.5f)

private fun near(cell: Float, thrTop: Float, thrBottom: Float, fadeStart: Float, fadeEnd: Float, soft: Float, alpha: Float, seed: Float) =
    BankLayer(true, cell, thrTop, thrBottom, -0.2f, 1.2f, fadeStart, fadeEnd, soft, alpha, seed, 1f)

private val SkyAnchors = listOf(
    SkyAnchor(0, far(0.6f, 0.66f, 0.78f, 0.3f, 0.65f, 0.22f, 0.45f, 3f), near(0.93f, 0.62f, 0.78f, 0.4f, 0.95f, 0.22f, 0.7f, 7f)),
    SkyAnchor(25, far(0.6f, 0.58f, 0.7f, 0.3f, 0.65f, 0.22f, 0.6f, 3f), near(0.93f, 0.55f, 0.7f, 0.4f, 0.95f, 0.22f, 0.95f, 7f)),
    SkyAnchor(55, far(0.6f, 0.52f, 0.66f, 0.27f, 0.67f, 0.22f, 0.7f, 3f), near(0.93f, 0.45f, 0.62f, 0.43f, 1.13f, 0.22f, 0.95f, 7f)),
    SkyAnchor(90, far(0.67f, 0.27f, 0.46f, 0.45f, 0.95f, 0.36f, 0.85f, 3f), near(1f, 0.4f, 0.56f, 0.5f, 1.15f, 0.34f, 0.95f, 7f)),
)

private fun blend(from: BankLayer, to: BankLayer, t: Float) = from.copy(
    cell = lerp(from.cell, to.cell, t),
    thrTop = lerp(from.thrTop, to.thrTop, t),
    thrBottom = lerp(from.thrBottom, to.thrBottom, t),
    fadeStart = lerp(from.fadeStart, to.fadeStart, t),
    fadeEnd = lerp(from.fadeEnd, to.fadeEnd, t),
    soft = lerp(from.soft, to.soft, t),
    alpha = lerp(from.alpha, to.alpha, t),
)

internal fun cloudStepPct(cloudPct: Int): Int {
    if (cloudPct <= 0) return 0
    return ((cloudPct + CLOUD_STEP_PCT / 2) / CLOUD_STEP_PCT * CLOUD_STEP_PCT).coerceIn(1, 100)
}

private fun skyDeck(cloudPct: Int, cloudLowPct: Int): BankDeck {
    val pct = cloudStepPct(cloudPct)
    val low = cloudLowPct.coerceIn(0, pct) / 100f
    val heavy = (CLOUDY_HEAVY * ((pct - CLOUDY_HEAVY_FROM_PCT) / (100f - CLOUDY_HEAVY_FROM_PCT)).coerceIn(0f, 1f) + LOW_CLOUD_HEAVY * low).coerceAtMost(1f)
    val upper = SkyAnchors.indexOfFirst { pct <= it.pct }
    if (upper < 0) return SkyAnchors.last().let { BankDeck(it.far, it.near, heavy, low = low) }
    val hi = SkyAnchors[upper]
    val lo = SkyAnchors[upper - 1]
    val t = (pct - lo.pct).toFloat() / (hi.pct - lo.pct)
    return BankDeck(blend(lo.far, hi.far, t), blend(lo.near, hi.near, t), heavy, low = low)
}

internal fun bankDeck(condition: WeatherCondition, cloudPct: Int = 0, cloudLowPct: Int = 0): BankDeck? =
    if (cloudPct > 0 && condition in SkyFamily) skyDeck(cloudPct, cloudLowPct) else legacyDeck(condition)

private fun legacyDeck(condition: WeatherCondition): BankDeck? = when (condition) {
    WeatherCondition.WEATHER_CONDITION_CLEAR, WeatherCondition.WEATHER_CONDITION_FOG -> null
    WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR -> BankDeck(
        far(0.6f, 0.58f, 0.7f, 0.3f, 0.65f, 0.22f, 0.6f, 3f),
        near(0.93f, 0.55f, 0.7f, 0.4f, 0.95f, 0.22f, 1f, 7f),
        0f,
    )
    WeatherCondition.WEATHER_CONDITION_PARTLY -> BankDeck(
        far(0.6f, 0.52f, 0.66f, 0.27f, 0.67f, 0.22f, 0.7f, 3f),
        near(0.93f, 0.45f, 0.62f, 0.43f, 1.13f, 0.22f, 1f, 7f),
        0f,
    )
    WeatherCondition.WEATHER_CONDITION_CLOUDS -> BankDeck(
        far(0.67f, 0.27f, 0.46f, 0.45f, 0.95f, 0.36f, 0.85f, 11f),
        near(1f, 0.4f, 0.56f, 0.5f, 1.15f, 0.34f, 0.95f, 13f),
        0.1f,
    )
    WeatherCondition.WEATHER_CONDITION_SHOWERS, WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS -> BankDeck(
        far(0.6f, 0.46f, 0.62f, 0.2f, 0.55f, 0.26f, 0.75f, 5f),
        near(0.93f, 0.5f, 0.7f, 0.25f, 0.6f, 0.26f, 1f, 9f),
        0.35f,
        ShowerCells(0.2f, 0.68f, 0.17f, 0.2f),
    )
    WeatherCondition.WEATHER_CONDITION_THUNDER, WeatherCondition.WEATHER_CONDITION_HAIL -> BankDeck(
        far(0.67f, 0.24f, 0.4f, 0.32f, 0.66f, 0.3f, 0.95f, 17f),
        near(1f, 0.33f, 0.52f, 0.34f, 0.68f, 0.26f, 1f, 19f),
        0.6f,
    )
    else -> BankDeck(
        far(0.67f, 0.26f, 0.42f, 0.32f, 0.66f, 0.3f, 0.9f, 11f),
        near(1f, 0.36f, 0.54f, 0.34f, 0.66f, 0.26f, 1f, 13f),
        0.4f,
    )
}

internal fun bankUnit(size: Size): Float = maxOf(size.height, size.width * BANK_WIDE_UNIT)

private const val BANK_WIDE_UNIT = 0.4f

internal fun showerCellX(deck: BankDeck, index: Int, drifted: Float): Float {
    val cells = deck.cells ?: return 0.5f
    val at = if (index == 0) cells.first else cells.second
    val x = at + drifted
    return x - floor(x)
}

private const val UNDERSIDE_GLOW = 0.7f
private const val TOP_GLOW = 0.3f
private const val ASPECT_STEP = 20f

internal data class SpriteKey(val layer: BankLayer, val cellsTall: Float, val tear: Float = 0f)

val LocalCloudSprites = staticCompositionLocalOf { CloudSprites() }

class CloudSprites internal constructor(
    private val inline: Boolean,
    private val tiles: (ImageBitmap) -> Shader = { ImageShader(it, TileMode.Repeated, TileMode.Clamp) },
    private val bake: suspend (SpriteKey) -> ImageBitmap,
) {
    constructor(inline: Boolean = false) : this(inline, bake = ::bakeSpriteAside)

    internal val leaves = LeafSprites(inline)
    private val ready = mutableStateMapOf<SpriteKey, ImageBitmap>()
    private val pending = HashSet<SpriteKey>()
    private val inlineBaked = HashMap<SpriteKey, ImageBitmap>()
    private val brushes = HashMap<ImageBitmap, ShaderBrush>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    internal fun key(layer: BankLayer, size: Size, tear: Float = 0f): SpriteKey {
        val cellsTall = layer.fadeEnd * size.height / (layer.cell * bankUnit(size))
        return SpriteKey(layer, (cellsTall * ASPECT_STEP).roundToInt().coerceAtLeast(1) / ASPECT_STEP, tear)
    }

    internal fun get(key: SpriteKey): ImageBitmap? {
        if (inline) return inlineBaked.getOrPut(key) { bakeSprite(key) }
        return ready[key] ?: run {
            if (pending.add(key)) scope.launch { ready[key] = bake(key) }
            null
        }
    }

    internal fun brush(image: ImageBitmap): ShaderBrush = brushes.getOrPut(image) { ShaderBrush(tiles(image)) }
}

private const val LEAN_TURN_MS = 2_000f

internal class SkyTravel {
    private var lastMs = 0L
    var deck = 0.0
        private set
    var drift = 0.0
        private set
    var leaves = 0L
        private set
    var blown = 0.0
        private set
    var lean = Float.NaN
        private set

    fun at(t: Long, scene: SkyScene): SkyTravel {
        val sign = if (scene.windTilt >= 0) 1 else -1
        val surged = scene.gusts?.let { it.warp(t) - it.warp(lastMs) } ?: (t - lastMs)
        leaves += surged
        blown += sign * leafPace(scene.windKmph).toDouble() * surged
        lean = if (lean.isNaN()) sign.toFloat() else (lean + sign * (t - lastMs) / LEAN_TURN_MS).coerceIn(-1f, 1f)
        deck += sign * deckWindBoost(scene.windKmph).toDouble() * surged
        drift += sign * (t - lastMs).toDouble()
        lastMs = t
        return this
    }
}

internal fun bankShiftPx(layer: BankLayer, unit: Float, travel: Double): Float {
    val cellPx = layer.cell * unit
    val periodPx = SPRITE_CELLS * cellPx
    return (travel * layer.loopsPerUnit * unit / SKY_LOOP_MS).mod(periodPx.toDouble()).toFloat() - periodPx
}

internal fun bankLayers(deck: BankDeck, wet: Boolean) = if (wet) deck.layers.map { it.copy(ragged = true) } + scudLayer(deck) else deck.layers

@Suppress("ktlint:standard:max-line-length")
internal fun DrawScope.drawSpriteBanks(
    sprites: CloudSprites,
    deck: BankDeck,
    travel: Double,
    colors: SkyColors,
    tear: Float = 0f,
    dusk: Twilight = Twilight.None,
    wet: Boolean = false,
) {
    if (size.minDimension <= 0f) return
    val unit = bankUnit(size)
    bankLayers(deck, wet).forEach { layer ->
        val image = sprites.get(sprites.key(layer, size, tear)) ?: return@forEach
        val cellPx = layer.cell * unit
        val k = cellPx / SPRITE_PX_PER_CELL
        val periodPx = SPRITE_CELLS * cellPx
        val shift = bankShiftPx(layer, unit, travel)
        val palette = duskPalette(colors.darkTheme)
        val lit = lerpColor(colors.bankTone(layer.near, lit = true, heavy = deck.heavy, night = dusk.cloudNight), palette.topside, dusk.cloudLit * TOP_GLOW)
        val shade = lerpColor(
            colors.bankTone(layer.near, lit = false, heavy = deck.heavy, night = dusk.cloudNight),
            palette.underside(dusk.cloudDull),
            dusk.cloudLit * UNDERSIDE_GLOW,
        )
        val filter = ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    lit.red - shade.red, 0f, 0f, 0f, shade.red * 255,
                    0f, lit.green - shade.green, 0f, 0f, shade.green * 255,
                    0f, 0f, lit.blue - shade.blue, 0f, shade.blue * 255,
                    0f, 0f, 0f, layer.alpha, 0f,
                ),
            ),
        )
        val brush = sprites.brush(image)
        val texHeight = image.height.toFloat()
        val drawnHeight = layer.fadeEnd * size.height
        val stretch = 1 + LOW_CLOUD_STRETCH * deck.low
        translate(shift, 0f) {
            scale(k, drawnHeight * stretch / texHeight, Offset.Zero) {
                drawRect(brush, Offset.Zero, Size((size.width + 2 * periodPx) / k, texHeight), colorFilter = filter)
            }
        }
    }
}
