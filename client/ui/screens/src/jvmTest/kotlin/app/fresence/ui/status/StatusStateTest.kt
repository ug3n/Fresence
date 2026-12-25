package app.fresence.ui.status

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.resolveCard
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.onboarding.sample.Sample
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class StatusStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.state() = closing(StatusState(agent, clock, TimeZone.UTC)).also { runCurrent() }

    private fun friendView(room: app.fresence.model.RoomId = Sample.friends) =
        resolveCard(agent.model.value.cards.getValue(room).getValue(Sample.me).card, emptySet(), emptyMap(), clock.now())

    @Test
    fun hidingSealsTheCardForFriendsInEveryRoomAndShowingUpOpensItAgain() = runTestOnMain {
        val status = state()
        status.hide(IncognitoChoice.HOUR, "in class")
        runCurrent()

        assertEquals(HiddenLine("in class", clock.now() + 1.hours), status.ui.value.hidden)
        for (room in listOf(Sample.friends, Sample.office, Sample.weekend)) {
            val sealed = assertNotNull(friendView(room).sealed)
            assertEquals("in class", sealed.note)
            assertEquals(clock.now() + 1.hours, sealed.until)
        }

        status.show()
        runCurrent()
        assertNull(status.ui.value.hidden)
        assertNull(friendView().sealed)
    }

    @Test
    fun hidingUntilTurnedOffHasNoEndAndANoteEditKeepsTheEnd() = runTestOnMain {
        val status = state()
        status.hide(IncognitoChoice.UNTIL_TURNED_OFF, null)
        runCurrent()
        assertEquals(HiddenLine(null, null), status.ui.value.hidden)

        status.hide(IncognitoChoice.QUARTER_HOUR)
        runCurrent()
        status.setNote("meeting")
        runCurrent()
        assertEquals(HiddenLine("meeting", clock.now() + 15.minutes), status.ui.value.hidden)
    }

    @Test
    fun hiddenEndsOnItsOwnWhenTheTimeComes() = runTestOnMain {
        val status = state()
        status.hide(IncognitoChoice.QUARTER_HOUR)
        runCurrent()
        assertNotNull(friendView().sealed)

        agent.advance(16.minutes)
        runCurrent()
        assertNull(status.ui.value.hidden)
        assertNull(friendView().sealed)
    }
}
