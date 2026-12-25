package app.fresence.card.sky

import androidx.compose.ui.util.lerp
import fresence.content.v1.WeatherCondition
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val ClearSkies = setOf(
    WeatherCondition.WEATHER_CONDITION_CLEAR,
    WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR,
    WeatherCondition.WEATHER_CONDITION_PARTLY,
)
private val BrokenSkies = setOf(WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, WeatherCondition.WEATHER_CONDITION_PARTLY)
private val DrySkies = ClearSkies + WeatherCondition.WEATHER_CONDITION_CLOUDS

// A rainbow needs the sun below ~42 degrees; the share of daylight passed stands in for elevation.
private const val LOW_SUN_SHARE = 0.3f
private const val HEAT_FROM_C = 32.0
private const val HEAT_STRONG_C = 38.0
private const val HEAT_FIRST_LEVEL = 0.35f
private const val FROST_FROM_C = -10.0
private const val FROST_FULL_C = -25.0
private const val FROST_FIRST_LEVEL = 0.2f
private const val DUST_BELOW_C = -20.0
private const val LEAF_WIND_KMH = 20.0
private val EquinoxDay = 12.hours

// Between an equinox and the next solstice the day is shorter than 12 hours only in autumn,
// whichever hemisphere the place is in.
private val EquinoxToSolsticeMonths = setOf(Month.MARCH, Month.APRIL, Month.MAY, Month.SEPTEMBER, Month.OCTOBER, Month.NOVEMBER)

internal fun rainbowVisible(weather: WeatherNow, now: Instant): Boolean {
    val clock = skyClock(weather, now)
    val sunLow = clock.dayProgress !in LOW_SUN_SHARE..(1 - LOW_SUN_SHARE)
    val sunAndRain = weather.condition == WeatherCondition.WEATHER_CONDITION_SHOWERS || weather.condition in BrokenSkies && weather.precipMm > 0
    return clock.isDay && sunLow && sunAndRain
}

private val WeatherNow.skyTempC: Double get() = feelsC ?: tempC

internal fun heatLevel(weather: WeatherNow): Float {
    val feels = weather.skyTempC
    if (feels < HEAT_FROM_C) return 0f
    return lerp(HEAT_FIRST_LEVEL, 1f, ((feels - HEAT_FROM_C) / (HEAT_STRONG_C - HEAT_FROM_C)).toFloat().coerceIn(0f, 1f))
}

internal fun frostLevel(weather: WeatherNow): Float {
    val feels = weather.skyTempC
    if (feels > FROST_FROM_C) return 0f
    return lerp(FROST_FIRST_LEVEL, 1f, ((FROST_FROM_C - feels) / (FROST_FROM_C - FROST_FULL_C)).toFloat().coerceIn(0f, 1f))
}

internal fun hazeVisible(weather: WeatherNow): Boolean = heatLevel(weather) > 0f && weather.condition in ClearSkies

internal fun frostVisible(weather: WeatherNow): Boolean = frostLevel(weather) > 0f

internal fun diamondDustVisible(weather: WeatherNow): Boolean = weather.skyTempC < DUST_BELOW_C && weather.condition in ClearSkies

internal fun leafFallVisible(weather: WeatherNow, now: Instant): Boolean {
    val sunrise = weather.sunrise ?: return false
    val sunset = weather.sunset ?: return false
    val autumn = now.toLocalDateTime(TimeZone.UTC).month in EquinoxToSolsticeMonths && sunset - sunrise < EquinoxDay
    return autumn && weather.condition in DrySkies && (weather.windKmh ?: 0.0) >= LEAF_WIND_KMH
}
