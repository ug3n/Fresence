package app.fresence.client.collect

import fresence.content.v1.Sleep
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val PAST_NIGHTS = 9

data class SleepStage(val start: Instant, val end: Instant, val asleep: Boolean)

data class SleepSession(val start: Instant, val end: Instant, val stages: List<SleepStage> = emptyList())

data class SleepReading(val minutes: Int, val past: List<Int>)

fun sleepMinutes(sessions: List<SleepSession>, dayStart: Instant): Int? = nightMinutes(sessions, dayStart, Instant.MAX)

fun sleepReading(sessions: List<SleepSession>, midnightsFromToday: List<Instant>): SleepReading? {
    val last = sleepMinutes(sessions, midnightsFromToday.first()) ?: return null
    val past = midnightsFromToday.zipWithNext { later, earlier -> nightMinutes(sessions, earlier, later) ?: 0 }
    return SleepReading(last, past.take(PAST_NIGHTS).reversed())
}

fun midnightsBack(today: LocalDate, zone: ZoneId): List<Instant> = (0..PAST_NIGHTS).map { today.minusDays(it.toLong()).atStartOfDay(zone).toInstant() }

fun SleepReading.toSleep() = Sleep(duration = Duration.ofMinutes(minutes.toLong()), past_minutes = past)

private fun nightMinutes(sessions: List<SleepSession>, from: Instant, until: Instant): Int? {
    val night = sessions.filter { it.end >= from && it.end < until }
    if (night.isEmpty()) return null
    return night.sumOf { it.asleepMinutes() }
}

private fun SleepSession.asleepMinutes(): Int {
    val asleep = if (stages.isEmpty()) listOf(SleepStage(start, end, asleep = true)) else stages.filter { it.asleep }
    return asleep.sumOf { Duration.between(it.start, it.end).toMinutes() }.toInt()
}

fun healthSteps(total: Long?, hourly: Map<Int, Long>, hour: Int): StepsReading? {
    if (total == null || total <= 0) return null
    return StepsReading(total, List(hour + 1) { hourly[it] ?: 0L })
}

suspend fun preferredSteps(health: StepsReading?, healthCounts: Boolean, sensor: suspend () -> StepsReading?): StepsReading? =
    if (healthCounts) health else health ?: sensor()
