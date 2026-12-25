package app.fresence.card.sky

import kotlin.math.abs
import kotlin.time.Instant

internal data class SkyClock(val dayLengthMin: Float, val sinceSunriseMin: Float) {
    private val nightLengthMin: Float get() = MINUTES_PER_DAY - dayLengthMin
    val isDay: Boolean get() = sinceSunriseMin < dayLengthMin
    val dayProgress: Float get() = arcProgress(sinceSunriseMin, 0f, dayLengthMin)
    val nightProgress: Float get() = arcProgress(sinceSunriseMin - dayLengthMin, 0f, nightLengthMin)
    val nearestEvent: SunEvent
        get() {
            val sunset = sinceSunriseMin - dayLengthMin
            val sunrise = if (isDay) -sinceSunriseMin else MINUTES_PER_DAY - sinceSunriseMin
            return if (abs(sunset) <= abs(sunrise)) SunEvent(sunset, rising = false) else SunEvent(sunrise, rising = true)
        }
}

internal data class SunEvent(val minutesToNight: Float, val rising: Boolean)

private val DefaultSkyClock = SkyClock(dayLengthMin = 780f, sinceSunriseMin = 390f)

internal fun sunClock(sunrise: Instant, sunset: Instant, now: Instant): SkyClock? = if (sunset <= sunrise) {
    null
} else {
    SkyClock(
        dayLengthMin = (sunset - sunrise).inWholeMinutes.toFloat().coerceAtMost(MINUTES_PER_DAY),
        sinceSunriseMin = wrapDay((now - sunrise).inWholeMinutes.toFloat()),
    )
}

internal fun skyClock(weather: WeatherNow?, now: Instant): SkyClock {
    val sunrise = weather?.sunrise ?: return DefaultSkyClock
    val sunset = weather.sunset ?: return DefaultSkyClock
    return sunClock(sunrise, sunset, now) ?: DefaultSkyClock
}

private const val MINUTES_PER_DAY = 1440f

private fun arcProgress(pos: Float, start: Float, end: Float): Float = if (end > start) ((pos - start) / (end - start)).coerceIn(0f, 1f) else 0f

private fun wrapDay(min: Float): Float = (min % MINUTES_PER_DAY + MINUTES_PER_DAY) % MINUTES_PER_DAY
