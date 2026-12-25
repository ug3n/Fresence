package app.fresence.card.sky

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import fresence.content.v1.WeatherCondition

internal const val GOLDEN_START_MIN = -60f
internal const val CIVIL_END_MIN = 20f
private const val GOLDEN_FULL_MIN = -50f
private const val HANDOVER_FROM_MIN = -26f
private const val HANDOVER_TO_MIN = -14f
private const val CIVIL_PEAK_END_MIN = 8f
private const val SUN_LINGER_MIN = 8f
internal const val CLOUD_LIT_FROM_PCT = 30
private const val CLOUD_LIT_FULL_PCT = 60
private const val RAIN_DECK_LIT = 0.3f
private const val FOG_OPENNESS = 0.2f
private const val OVERCAST_OPENNESS = 0.35f
private const val OPENNESS_LOSS = 0.65f
private const val OPENNESS_FROM_PCT = 40
private const val HAZE_OPENNESS_LOSS = 0.5f

internal data class TwilightBands(val golden: Float, val civil: Float)

internal fun twilightBands(minutesToNight: Float): TwilightBands {
    val golden = smoothStep(GOLDEN_START_MIN, GOLDEN_FULL_MIN, minutesToNight) * (1 - smoothStep(HANDOVER_FROM_MIN, HANDOVER_TO_MIN, minutesToNight))
    val civil = smoothStep(HANDOVER_FROM_MIN, HANDOVER_TO_MIN, minutesToNight) * (1 - smoothStep(CIVIL_PEAK_END_MIN, CIVIL_END_MIN, minutesToNight))
    return TwilightBands(golden, civil)
}

internal fun nightFraction(minutesToNight: Float): Float = smoothStep(0f, CIVIL_END_MIN, minutesToNight)

private fun moonFraction(event: SunEvent): Float =
    if (event.rising) smoothStep(SUN_LINGER_MIN, CIVIL_END_MIN, event.minutesToNight) else nightFraction(event.minutesToNight)

internal fun skyOpenness(condition: WeatherCondition, cloudPct: Int, haze: Float): Float {
    val sheltered = deckHeaviness(condition, 0f) != null || condition == WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS
    val open = when {
        sheltered -> 0f
        condition == WeatherCondition.WEATHER_CONDITION_FOG -> FOG_OPENNESS
        condition == WeatherCondition.WEATHER_CONDITION_CLOUDS && cloudPct <= 0 -> OVERCAST_OPENNESS
        else -> 1 - OPENNESS_LOSS * smoothStep(OPENNESS_FROM_PCT.toFloat(), 100f, cloudPct.toFloat())
    }
    return open * (1 - HAZE_OPENNESS_LOSS * haze)
}

internal fun cloudLitShare(cloudPct: Int, sheltered: Boolean): Float =
    smoothStep(CLOUD_LIT_FROM_PCT.toFloat(), CLOUD_LIT_FULL_PCT.toFloat(), cloudPct.toFloat()) * if (sheltered) RAIN_DECK_LIT else 1f

internal data class Twilight(
    val golden: Float,
    val civil: Float,
    val nightIn: Float,
    val sunUp: Float,
    val cloudLit: Float,
    val rising: Boolean,
    val cloudDull: Float = 0f,
    val lightWashIn: Float = nightIn,
    val moonIn: Float = nightIn,
    val cloudNight: Float = nightIn,
) {
    val active: Boolean get() = golden > 0f || civil > 0f

    fun washIn(dark: Boolean): Float = if (dark) nightIn else lightWashIn

    val sunWarmth: Float get() = (WARM_SUN_GOLDEN * golden + WARM_SUN_CIVIL * civil).coerceAtMost(1f)

    companion object {
        val None = Twilight(0f, 0f, 1f, 0f, 0f, false)

        fun at(event: SunEvent, isDay: Boolean, openness: Float, cloudPct: Int, sheltered: Boolean): Twilight {
            val bands = twilightBands(event.minutesToNight)
            return Twilight(
                golden = bands.golden * openness,
                civil = bands.civil * openness,
                nightIn = if (isDay) 0f else nightFraction(event.minutesToNight),
                sunUp = if (isDay) 1f else 1 - smoothStep(0f, SUN_LINGER_MIN, event.minutesToNight),
                cloudLit = (bands.golden * GOLDEN_CLOUD_LIT + bands.civil).coerceAtMost(1f) * cloudLitShare(cloudPct, sheltered),
                rising = event.rising,
                cloudDull = smoothStep(CLOUD_DULL_FROM_PCT, 100f, cloudPct.toFloat()),
                lightWashIn = if (isDay) 0f else smoothStep(LIGHT_WASH_FROM_MIN, LIGHT_WASH_TO_MIN, event.minutesToNight),
                moonIn = if (isDay) 0f else moonFraction(event),
                cloudNight = smoothStep(CLOUD_NIGHT_FROM_MIN, CIVIL_END_MIN, event.minutesToNight),
            )
        }
    }
}

private const val WARM_SUN_GOLDEN = 0.8f
private const val WARM_SUN_CIVIL = 0.9f
private const val GOLDEN_CLOUD_LIT = 0.55f
private const val UNDERSIDE_HUE = 28f
private const val TOPSIDE_HUE = 24f
private const val CLOUD_DULL_FROM_PCT = 50f
private const val CLOUD_NIGHT_FROM_MIN = -10f
private const val LIGHT_WASH_FROM_MIN = 8f
private const val LIGHT_WASH_TO_MIN = 34f

internal class DuskPalette(dark: Boolean) {
    val blue = Color.hsl(228f, 0.72f, if (dark) 0.2f else 0.5f)
    val mauve = Color.hsl(285f, 0.45f, if (dark) 0.34f else 0.55f)
    val pink = Color.hsl(338f, 0.72f, if (dark) 0.5f else 0.62f)
    val orange = Color.hsl(18f, 0.95f, if (dark) 0.52f else 0.58f)
    val amber = Color.hsl(36f, 0.95f, if (dark) 0.54f else 0.6f)
    val pale = Color.hsl(46f, 1f, if (dark) 0.78f else 0.72f)
    private val undersideClear = Color.hsl(UNDERSIDE_HUE, 0.72f, if (dark) 0.52f else 0.58f)
    private val undersideOvercast = Color.hsl(UNDERSIDE_HUE, 0.26f, if (dark) 0.4f else 0.56f)
    val topside = Color.hsl(TOPSIDE_HUE, 0.5f, if (dark) 0.8f else 0.82f)

    fun underside(dull: Float): Color = lerp(undersideClear, undersideOvercast, dull)

    val strong = if (dark) 1f else 0.8f
    val blueStrength = if (dark) 0.55f else 0.34f
}

private val DarkDusk = DuskPalette(dark = true)
private val LightDusk = DuskPalette(dark = false)

internal fun duskPalette(dark: Boolean): DuskPalette = if (dark) DarkDusk else LightDusk

internal class DuskPainter(private val look: Twilight) {
    private val skyBrush = LastBrush()
    private val leftBrush = LastBrush()
    private val rightBrush = LastBrush()

    private val civilShare: Float get() = look.civil / (look.civil + look.golden).coerceAtLeast(MIN_WEIGHT)

    fun DrawScope.drawSkyBands(dark: Boolean) {
        val brush = skyBrush.of(Triple(dark, size.height, look)) { skyBands(duskPalette(dark)) }
        drawRect(brush)
    }

    private fun skyBands(p: DuskPalette): Brush {
        val g = look.golden
        val c = look.civil
        val horizon = lerp(p.amber, p.orange, civilShare)
        return Brush.verticalGradient(
            0f to p.blue.copy(alpha = p.blueStrength * c),
            0.35f to p.mauve.copy(alpha = 0.26f * c * p.strong),
            0.6f to lerp(p.amber, p.pink, civilShare).copy(alpha = (0.3f * c + 0.1f * g) * p.strong),
            0.85f to horizon.copy(alpha = (0.4f * c + 0.3f * g) * p.strong),
            1f to horizon.copy(alpha = (0.52f * c + 0.5f * g) * p.strong),
        )
    }

    fun DrawScope.drawGlare(dark: Boolean, sunX: Float, sceneStart: Float) {
        val strength = (GLARE_GOLDEN * look.golden + GLARE_CIVIL * look.civil) * duskPalette(dark).strong
        if (strength <= 0f) return
        val center = Offset(sunX, size.height)
        val reachLeft = (sunX - sceneStart * GLARE_TEXT_SHARE).coerceIn(size.width * GLARE_MIN_REACH, size.width * GLARE_MAX_REACH)
        val reachRight = (size.width - sunX + size.width * GLARE_OVERSHOOT).coerceIn(size.width * GLARE_MIN_REACH, size.width * GLARE_MAX_REACH)
        clipRect(right = sunX) { drawHalf(leftBrush, dark, center, reachLeft, strength) }
        clipRect(left = sunX) { drawHalf(rightBrush, dark, center, reachRight, strength) }
    }

    private fun DrawScope.drawHalf(cache: LastBrush, dark: Boolean, center: Offset, reach: Float, strength: Float) {
        val p = duskPalette(dark)
        val brush = cache.of(Triple(look, center, reach)) {
            val core = lerp(p.pale, p.orange, civilShare)
            Brush.radialGradient(
                0f to core.copy(alpha = strength),
                0.3f to lerp(p.amber, p.orange, civilShare).copy(alpha = strength * 0.55f),
                0.65f to p.orange.copy(alpha = strength * 0.16f),
                1f to p.orange.copy(alpha = 0f),
                center = center,
                radius = reach,
            )
        }
        val flatten = size.height * GLARE_HEIGHT / reach
        scale(1f, flatten, center) { drawCircle(brush, reach, center) }
    }
}

private const val MIN_WEIGHT = 0.0001f
private const val GLARE_GOLDEN = 0.5f
private const val GLARE_CIVIL = 0.42f
private const val GLARE_TEXT_SHARE = 0.9f
private const val GLARE_MIN_REACH = 0.28f
private const val GLARE_MAX_REACH = 0.95f
private const val GLARE_OVERSHOOT = 0.35f
private const val GLARE_HEIGHT = 0.62f
