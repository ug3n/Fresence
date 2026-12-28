package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WidgetsStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.state() = closing(WidgetsState(agent, clock)).also { runCurrent() }

    @Test
    fun roomsAreOfferedByNameAndKeyedByTheirIdHex() = runTestOnMain {
        val targets = state().targets

        val friends = targets.rooms.first { it.title == "Friends" }
        assertEquals(Sample.friends.bytes.hex(), friends.id)
        assertFalse(targets.rooms.any { it.title == "Book club" }, "a room still waiting for its key has nothing to show")
    }

    @Test
    fun friendsAreEveryOtherMemberOnceWithTheNameOnTheirCard() = runTestOnMain {
        val targets = state().targets

        assertTrue(targets.friends.none { it.id == Sample.me.bytes.hex() })
        assertEquals(targets.friends.size, targets.friends.map { it.id }.toSet().size)
        assertEquals("Theo", targets.friends.first { it.id == Sample.theo.bytes.hex() }.name)
    }

    @Test
    fun aDeletedAccountIsNotOffered() = runTestOnMain {
        val targets = state().targets

        assertTrue(targets.friends.none { it.id == Sample.mira.bytes.hex() })
    }
}
