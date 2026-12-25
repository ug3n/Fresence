package app.fresence.card.sky

import androidx.compose.ui.util.lerp
import fresence.content.v1.WeatherCondition
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin
import kotlin.time.Instant

private const val SUN_HIDDEN_PCT = 90
private val PrecipSteps = listOf(0.1f to 0f, 0.5f to 0.2f, 2.5f to 0.5f, 7.5f to 0.8f, 30f to 1f)
private const val CLEAR_HM = 100f
private const val FOG_CODE_MIN_HAZE = 0.6f
private val HazeSteps = listOf(1f to 0f, 2f to 0.25f, 10f to 0.6f, 50f to 0.9f, 100f to 1f)
private const val LIGHT_RAIN_MM = 0.5f
private const val DRIZZLE_FLOOR_MM = 0.2f
private val SnowSteps = listOf(0.1f to 0f, 0.5f to 0.25f, 1f to 0.45f, 2.5f to 0.75f, 6f to 1f)
internal const val UNMEASURED_SNOW_CM = 0.5f
internal const val UNMEASURED_SNOW_SHARE = 0.5f
private const val MIN_SLEET_SNOW_SHARE = 0.2f
private const val MAX_SLEET_SNOW_SHARE = 0.8f
private const val WATER_MM_PER_SNOW_CM = 10f / 7f
private const val MAX_WIND_TILT_DEG = 24f
internal const val STRONG_WIND_KMPH = 40f
private const val COLD_C = -5f
private const val HOT_C = 32f
internal const val FREEZING_FROST_LEVEL = 0.5f

internal class SkyScene(weather: WeatherNow?, now: Instant) {
    val condition = weather?.condition?.takeIf { it != WeatherCondition.WEATHER_CONDITION_UNSPECIFIED } ?: WeatherCondition.WEATHER_CONDITION_CLOUDS
    private val clock = skyClock(weather, now)
    val isDay = clock.isDay
    val cloudPct = weather?.cloudPct ?: 0
    val cloudLowPct = weather?.cloudLowPct ?: 0
    val lowCloud = cloudLowPct / 100f
    val showsSun = condition in SunnyConditions || (condition == WeatherCondition.WEATHER_CONDITION_CLOUDS && cloudPct in 1..SUN_HIDDEN_PCT)
    val showsSleet = condition == WeatherCondition.WEATHER_CONDITION_SLEET
    val showsRain = condition in RainyConditions && !showsSleet
    val showsFreezing = condition == WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN
    val showsDrizzle = condition == WeatherCondition.WEATHER_CONDITION_DRIZZLE
    val showsSnow = condition == WeatherCondition.WEATHER_CONDITION_SNOW || condition == WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS
    val showsGrains = condition == WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS
    val showsHail = condition == WeatherCondition.WEATHER_CONDITION_HAIL
    val showsFlash = condition == WeatherCondition.WEATHER_CONDITION_THUNDER || condition == WeatherCondition.WEATHER_CONDITION_HAIL
    val showsClouds = condition != WeatherCondition.WEATHER_CONDITION_FOG && (condition != WeatherCondition.WEATHER_CONDITION_CLEAR || cloudPct > 0)

    private val precipMM = weather?.precipMm?.toFloat()?.let { rainFloor(condition, it) } ?: when {
        showsSnow || showsGrains -> 1f
        showsRain -> 2f
        showsSleet -> 1f
        showsDrizzle -> 0.3f
        else -> 0f
    }
    val haze = skyHaze(condition, weather?.visibilityHm ?: 0)
    val snowShare = weather?.let { sleetSnowShare(it.precipMm.toFloat(), it.snowCm.toFloat()) } ?: UNMEASURED_SNOW_SHARE
    val windKmph = weather?.windKmh?.toFloat() ?: 6f
    val windy = windKmph >= STRONG_WIND_KMPH
    val gusts = weather?.gustKmh?.let { GustSurges.of(windKmph, it.toFloat()) }
    val showsWind = showsClouds && (windy || gusts != null)
    val showsRainbow = weather != null && rainbowVisible(weather, now)
    val showsHaze = weather != null && hazeVisible(weather)
    val hazeLevel = if (showsHaze && weather != null) heatLevel(weather) else 0f
    val frostLevel = maxOf(weather?.let(::frostLevel) ?: 0f, if (showsFreezing) FREEZING_FROST_LEVEL else 0f)
    val showsFrost = frostLevel > 0f
    val showsDust = weather != null && diamondDustVisible(weather)
    val showsLeaves = weather != null && leafFallVisible(weather, now)
    private val windDirDeg = weather?.windDirDeg?.toFloat() ?: 0f
    private val snowCm = weather?.snowCm?.toFloat()?.takeIf { it > 0f } ?: UNMEASURED_SNOW_CM
    val intensity = if (showsSnow) snowIntensity(snowCm) else precipIntensity(precipMM)
    val windTilt = (-(windKmph / STRONG_WIND_KMPH) * MAX_WIND_TILT_DEG * sin(windDirDeg * PI / 180).toFloat())
        .coerceIn(-MAX_WIND_TILT_DEG, MAX_WIND_TILT_DEG)
    val warmth = (((weather?.tempC?.toFloat() ?: 15f) - COLD_C) / (HOT_C - COLD_C)).coerceIn(0f, 1f)

    val twilight = Twilight.at(clock.nearestEvent, isDay, skyOpenness(condition, cloudPct, haze), cloudPct, deckHeaviness(condition, 0f) != null)
    val dayProgress = clock.dayProgress
    val sunProgress = if (!isDay && twilight.rising) 0f else dayProgress
    val nightProgress = clock.nightProgress

    private val moon = moonPhase(now)
    val waxing = moon.waxing
    val moonIllum = moon.illumination
}

internal fun rainFloor(condition: WeatherCondition, mm: Float): Float = when (condition) {
    WeatherCondition.WEATHER_CONDITION_RAIN,
    WeatherCondition.WEATHER_CONDITION_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_THUNDER,
    WeatherCondition.WEATHER_CONDITION_HAIL,
    WeatherCondition.WEATHER_CONDITION_SLEET,
    -> mm.coerceAtLeast(LIGHT_RAIN_MM)
    WeatherCondition.WEATHER_CONDITION_DRIZZLE, WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN -> mm.coerceAtLeast(DRIZZLE_FLOOR_MM)
    else -> mm
}

internal fun precipIntensity(mm: Float): Float = logCurve(PrecipSteps, mm)

internal fun sleetSnowShare(precipMm: Float, snowCm: Float): Float {
    if (precipMm <= 0f || snowCm <= 0f) return UNMEASURED_SNOW_SHARE
    return (snowCm * WATER_MM_PER_SNOW_CM / precipMm).coerceIn(MIN_SLEET_SNOW_SHARE, MAX_SLEET_SNOW_SHARE)
}

internal fun snowIntensity(cm: Float): Float = logCurve(SnowSteps, cm)

internal fun visibilityHaze(hm: Int): Float = if (hm <= 0) 0f else logCurve(HazeSteps, CLEAR_HM / hm)

internal fun skyHaze(condition: WeatherCondition, hm: Int): Float {
    val fog = condition == WeatherCondition.WEATHER_CONDITION_FOG
    return when {
        hm > 0 -> visibilityHaze(hm).let { if (fog) maxOf(it, FOG_CODE_MIN_HAZE) else it }
        fog -> 1f
        else -> 0f
    }
}

private fun logCurve(steps: List<Pair<Float, Float>>, value: Float): Float {
    val above = steps.indexOfFirst { value <= it.first }
    if (above < 0) return 1f
    if (above == 0) return 0f
    val (from, fromLevel) = steps[above - 1]
    val (to, toLevel) = steps[above]
    return fromLevel + (toLevel - fromLevel) * ln(value / from) / ln(to / from)
}

internal fun deckHeaviness(condition: WeatherCondition, intensity: Float, lowCloud: Float = 0f): Float? = when (condition) {
    WeatherCondition.WEATHER_CONDITION_RAIN -> lerp(0.08f, 0.95f, intensity)
    WeatherCondition.WEATHER_CONDITION_DRIZZLE -> lerp(0.15f, 0.45f, intensity)
    WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN -> lerp(0.25f, 0.75f, intensity)
    WeatherCondition.WEATHER_CONDITION_SHOWERS -> lerp(0.2f, 0.7f, intensity)
    WeatherCondition.WEATHER_CONDITION_SLEET -> lerp(0.12f, 0.8f, intensity)
    WeatherCondition.WEATHER_CONDITION_SNOW -> lerp(0.15f, 0.85f, intensity)
    WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS -> lerp(0.2f, 0.65f, intensity)
    WeatherCondition.WEATHER_CONDITION_THUNDER, WeatherCondition.WEATHER_CONDITION_HAIL -> lerp(0.4f, 1f, intensity)
    else -> null
}?.let { (it + LOW_CLOUD_PRECIP_DARKEN * lowCloud).coerceAtMost(1f) }

private const val LOW_CLOUD_PRECIP_DARKEN = 0.15f

internal val SunnyConditions = setOf(
    WeatherCondition.WEATHER_CONDITION_CLEAR,
    WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR,
    WeatherCondition.WEATHER_CONDITION_PARTLY,
    WeatherCondition.WEATHER_CONDITION_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS,
)
private val RainyConditions = setOf(
    WeatherCondition.WEATHER_CONDITION_RAIN,
    WeatherCondition.WEATHER_CONDITION_SLEET,
    WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN,
    WeatherCondition.WEATHER_CONDITION_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_THUNDER,
    WeatherCondition.WEATHER_CONDITION_HAIL,
)
