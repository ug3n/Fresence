package app.fresence.card.sky

import app.fresence.model.toInstant
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

internal data class ForecastHour(val at: Instant, val condition: WeatherCondition, val tempC: Double)

internal data class WeatherNow(
    val place: String,
    val condition: WeatherCondition,
    val tempC: Double,
    val precipMm: Double = 0.0,
    val windKmh: Double? = null,
    val windDirDeg: Double? = null,
    val sunrise: Instant? = null,
    val sunset: Instant? = null,
    val hours: List<ForecastHour> = emptyList(),
    val snowCm: Double = 0.0,
    val visibilityHm: Int = 0,
    val cloudPct: Int = 0,
    val cloudLowPct: Int = 0,
    val feelsC: Double? = null,
    val gustKmh: Double? = null,
)

private fun Weather.datedHours() = hours.mapNotNull { hour -> hour.at?.let { hour to it.toInstant() } }.sortedBy { it.second }

private fun List<Pair<WeatherHour, Instant>>.matching(now: Instant): WeatherHour? = (lastOrNull { it.second <= now } ?: firstOrNull())?.first

/** The hour matching the clock: the last one started, else the first; null for a forecast without hours. */
fun Weather.hourAt(now: Instant): WeatherHour? = datedHours().matching(now)

internal fun Weather.at(now: Instant): WeatherNow? {
    val dated = datedHours()
    val current = dated.matching(now) ?: return null
    val day = days.lastOrNull { it.sunrise?.toInstant()?.let { rise -> rise <= now } == true } ?: days.firstOrNull()
    val windy = current.wind_kmh > 0
    return WeatherNow(
        place = place,
        condition = current.condition,
        tempC = current.temp_c.toDouble(),
        precipMm = current.precip_mm.toDouble(),
        snowCm = current.snow_cm.toDouble(),
        visibilityHm = current.visibility_hm,
        // proto3 sends no zero: 0 means the hour has no feels-like value
        feelsC = current.feels_c.takeIf { it != 0 }?.toDouble(),
        windKmh = current.wind_kmh.toDouble().takeIf { windy },
        windDirDeg = current.wind_dir_deg.toDouble().takeIf { windy },
        gustKmh = current.gust_kmh.toDouble().takeIf { it > 0 },
        sunrise = day?.sunrise?.toInstant(),
        sunset = day?.sunset?.toInstant(),
        hours = dated.filter { it.second > now }.map { (hour, at) -> ForecastHour(at, hour.condition, hour.temp_c.toDouble()) },
        cloudPct = current.cloud_pct,
        cloudLowPct = current.cloud_low_pct,
    )
}

data class Daylight(val isDay: Boolean, val progress: Float, val next: Instant)

internal fun daylight(weather: WeatherNow?, now: Instant): Daylight? {
    val sunrise = weather?.sunrise ?: return null
    val sunset = weather.sunset ?: return null
    val clock = sunClock(sunrise, sunset, now) ?: return null
    return if (clock.isDay) Daylight(true, clock.dayProgress, nextAfter(sunset, now)) else Daylight(false, 0f, nextAfter(sunrise, now))
}

private fun nextAfter(daily: Instant, now: Instant): Instant = daily + (floor((now - daily) / 1.days) + 1).days

private const val COMPASS_POINTS = 8
private const val DEGREES_PER_POINT = 45.0
private const val FULL_TURN_DEG = 360.0

fun windDirectionIndex(fromDeg: Double): Int = (((fromDeg % FULL_TURN_DEG) + FULL_TURN_DEG) % FULL_TURN_DEG / DEGREES_PER_POINT).roundToInt() % COMPASS_POINTS

fun WeatherCondition.symbol(isDay: Boolean): String = when (this) {
    WeatherCondition.WEATHER_CONDITION_CLEAR -> if (isDay) "wb_sunny" else "bedtime"
    WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, WeatherCondition.WEATHER_CONDITION_PARTLY -> if (isDay) "partly_cloudy_day" else "partly_cloudy_night"
    WeatherCondition.WEATHER_CONDITION_FOG -> "foggy"
    WeatherCondition.WEATHER_CONDITION_DRIZZLE -> "rainy_light"
    WeatherCondition.WEATHER_CONDITION_RAIN, WeatherCondition.WEATHER_CONDITION_SLEET, WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN -> "rainy"
    WeatherCondition.WEATHER_CONDITION_SHOWERS -> "rainy_heavy"
    WeatherCondition.WEATHER_CONDITION_SNOW, WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS -> "weather_snowy"
    WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS -> "snowing"
    WeatherCondition.WEATHER_CONDITION_THUNDER -> "thunderstorm"
    WeatherCondition.WEATHER_CONDITION_HAIL -> "weather_hail"
    else -> "cloud"
}

enum class TempLayout { CELL, WIDE, SQUARE, DAYLIGHT, HOURLY }

fun tempLayout(cols: Int, rows: Int): TempLayout = when {
    cols >= DAYLIGHT_MIN_COLS && rows >= SQUARE_MIN_ROWS -> TempLayout.HOURLY
    cols >= DAYLIGHT_MIN_COLS -> TempLayout.DAYLIGHT
    cols > rows -> TempLayout.WIDE
    rows >= SQUARE_MIN_ROWS -> TempLayout.SQUARE
    else -> TempLayout.CELL
}

sealed interface HourColumn {
    val at: Instant

    data class Forecast(override val at: Instant, val condition: WeatherCondition, val tempC: Double, val isDay: Boolean, val isNow: Boolean) : HourColumn

    data class Sun(override val at: Instant, val rising: Boolean) : HourColumn
}

internal fun hourColumns(weather: WeatherNow, now: Instant): List<HourColumn> {
    val current = HourColumn.Forecast(now, weather.condition, weather.tempC, daylight(weather, now)?.isDay ?: true, isNow = true)

    @Suppress("ktlint:standard:max-line-length")
    val upcoming = weather.hours.filter {
        it.at > now
    }.map { HourColumn.Forecast(it.at, it.condition, it.tempC, daylight(weather, it.at)?.isDay ?: true, isNow = false) }
    val last = upcoming.lastOrNull()?.at
    val sun = daylight(weather, now)?.takeIf { last != null && it.next < last }?.let { HourColumn.Sun(it.next, rising = !it.isDay) }
    return (listOf(current) + upcoming + listOfNotNull(sun)).sortedBy { it.at }.take(HOUR_COLUMNS)
}

private const val HOUR_COLUMNS = 6
internal const val DAYLIGHT_MIN_COLS = 4
internal const val SQUARE_MIN_ROWS = 2
