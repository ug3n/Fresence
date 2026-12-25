package app.fresence.card.sky

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Instant

data class MoonPhase(val illumination: Float, val waxing: Boolean)

private val KnownNewMoon = Instant.parse("2000-01-06T18:14:00Z")
private const val SYNODIC_MONTH_DAYS = 29.530588853
private const val SECONDS_PER_DAY = 86_400.0

fun moonAge(now: Instant): Double {
    val lunations = (now - KnownNewMoon).inWholeSeconds / SECONDS_PER_DAY / SYNODIC_MONTH_DAYS
    return lunations - floor(lunations)
}

fun moonPhaseAt(age: Double): MoonPhase = MoonPhase(illumination = ((1 - cos(2 * PI * age)) / 2).toFloat(), waxing = age < 0.5)

fun moonPhase(now: Instant): MoonPhase = moonPhaseAt(moonAge(now))

private const val MOON_PHASE_COUNT = 8

enum class MoonPhaseName {
    NEW,
    WAXING_CRESCENT,
    FIRST_QUARTER,
    WAXING_GIBBOUS,
    FULL,
    WANING_GIBBOUS,
    LAST_QUARTER,
    WANING_CRESCENT,
}

private const val FULL_MOON_AGE = 0.5

fun moonPhaseName(age: Double): MoonPhaseName = MoonPhaseName.entries[(age * MOON_PHASE_COUNT).roundToInt() % MOON_PHASE_COUNT]

data class MoonNext(val toFull: Boolean, val days: Int)

fun moonNext(age: Double): MoonNext {
    val toFull = age < FULL_MOON_AGE
    val target = if (toFull) FULL_MOON_AGE else 1.0
    return MoonNext(toFull, ceil((target - age) * SYNODIC_MONTH_DAYS).toInt())
}
