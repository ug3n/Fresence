package app.fresence.card.tile

import fresence.content.v1.Element
import fresence.content.v1.Sleep
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import kotlin.test.Test
import kotlin.test.assertEquals

private fun slept(minutes: Int, past: List<Int> = emptyList()) = Night.Slept(minutes, past = past)

private fun text(text: String, estimate: Boolean = false) = Element(value_ = Value(text = TextValue(text = text, estimate = estimate))).reading()

private fun typed(minutes: Int, past: List<Int> = emptyList()) =
    Element(sleep = Sleep(duration = com.squareup.wire.Duration.ofSeconds(minutes * 60L, 0), past_minutes = past)).reading()

class SleepTileTest {
    @Test
    fun noValueIsNoNightYet() {
        assertEquals(Night.Missing, null.night())
        assertEquals(Night.Missing, text("").night())
    }

    @Test
    fun digitsAreMinutesSlept() = assertEquals(slept(503), text("503").night())

    @Test
    fun aTypedDurationIsMinutesSlept() = assertEquals(slept(503), typed(503).night())

    @Test
    fun aTypedNightKeepsThePastNights() = assertEquals(slept(440, listOf(420, 0, 510)), typed(440, listOf(420, 0, 510)).night())

    @Test
    fun estimatedNightKeepsTheMark() = assertEquals(Night.Slept(440, estimate = true), text("440", estimate = true).night())

    @Test
    fun textThatIsNotMinutesIsKeptAsIs() {
        assertEquals(Night.Unreadable("n/a"), text("n/a").night())
        assertEquals(Night.Unreadable("8h"), text("8h").night())
        assertEquals(Night.Unreadable("99999999999999999999"), text("99999999999999999999").night())
    }

    @Test
    fun spanSplitsMinutesIntoHoursAndMinutes() {
        assertEquals(SleepSpan(8, 23), sleepSpan(503))
        assertEquals(SleepSpan(0, 45), sleepSpan(45))
        assertEquals(SleepSpan(8, 0), sleepSpan(480))
    }

    @Test
    fun moodFollowsTheEightHourNorm() {
        assertEquals(SleepMood.SHORT, sleepMood(0))
        assertEquals(SleepMood.SHORT, sleepMood(359))
        assertEquals(SleepMood.ALMOST, sleepMood(360))
        assertEquals(SleepMood.ALMOST, sleepMood(479))
        assertEquals(SleepMood.ENOUGH, sleepMood(480))
        assertEquals(SleepMood.ENOUGH, sleepMood(840))
    }

    @Test
    fun barsEndWithLastNightAndPadMissingNightsInFront() {
        assertEquals(List(7) { 0 } + listOf(420, 510, 440), nightBars(slept(440, listOf(420, 510))))
        assertEquals(List(9) { 0 } + 440, nightBars(slept(440)))
    }

    @Test
    fun barsKeepTheNewestNightsWhenMoreArrive() {
        val past = (1..12).map { it * 10 }
        assertEquals((4..12).map { it * 10 } + 440, nightBars(slept(440, past)))
    }

    @Test
    fun noNightDrawsEmptyBars() {
        assertEquals(List(SHOWN_NIGHTS) { 0 }, nightBars(Night.Missing))
        assertEquals(List(SHOWN_NIGHTS) { 0 }, nightBars(Night.Unreadable("n/a")))
    }
}
