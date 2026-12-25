package app.fresence.client.collect

import fresence.content.v1.Steps
import java.time.LocalDate
import java.time.LocalDateTime

const val STEPS_GOAL = 10_000
const val HOURS_IN_DAY = 24

private val NO_STEPS = List(HOURS_IN_DAY) { 0L }

/**
 * Today's steps from a counter that only grows between reboots. [base] goes negative after a reboot
 * mid-day: the counter restarts at zero while today keeps the steps taken before it.
 * [hours] splits [steps] by hour of the local day. [boot] is the boot count behind [last], null when unknown.
 */
data class StepDay(val day: LocalDate, val base: Long, val last: Long, val hours: List<Long> = NO_STEPS, val boot: Int? = null) {
    val steps: Long get() = last - base
}

data class StepsReading(val steps: Long, val hours: List<Long>)

fun StepDay.reading(at: LocalDateTime) = StepsReading(steps, hours.take(at.hour + 1))

fun StepDay?.next(counter: Long, at: LocalDateTime, boot: Int? = null): StepDay {
    val day = at.toLocalDate()
    val rebooted = this != null && (counter < last || bootChanged(boot))
    val next = when {
        this == null -> StepDay(day, counter, counter).withUnattributedStepsIn(at.hour)
        this.day == day -> sameDay(counter, rebooted).withUnattributedStepsIn(at.hour)
        this.day == day.minusDays(1) -> StepDay(day, if (rebooted) 0 else last, counter).withUnattributedStepsIn(at.hour)
        this.day > day -> sameDay(counter, rebooted).withUnattributedStepsIn(latestHourWithSteps())
        else -> StepDay(day, counter, counter)
    }
    return next.copy(boot = boot ?: this?.boot)
}

private fun StepDay.bootChanged(current: Int?) = current != null && boot != null && current != boot

private fun StepDay.sameDay(counter: Long, rebooted: Boolean) = StepDay(day, if (rebooted) base - last else base, counter, hours)

private fun StepDay.latestHourWithSteps(): Int = hours.indexOfLast { it > 0 }.coerceAtLeast(0)

private fun StepDay.withUnattributedStepsIn(hour: Int): StepDay {
    val unattributed = steps - hours.sum()
    return copy(hours = hours.mapIndexed { i, steps -> if (i == hour) steps + unattributed else steps })
}

fun StepsReading.toSteps() = Steps(count = steps.toInt(), goal = STEPS_GOAL, per_hour = hours.map { it.toInt() })
