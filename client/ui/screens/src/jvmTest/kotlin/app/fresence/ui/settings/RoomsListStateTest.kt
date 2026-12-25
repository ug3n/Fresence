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

class RoomsListStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.list() = closing(RoomsListState(agent, clock)).also { runCurrent() }

    @Test
    fun everyRoomIsListedBesidesOneStillJoining() = runTestOnMain {
        val names = list().uiState.value.rows.map { it.name }

        assertEquals(listOf("Friends", "Weekend", "Office", "Old crew"), names)
    }

    @Test
    fun aRoomNamesTheOtherMembersOnlineAndNeverTheAccountItself() = runTestOnMain {
        val friends = list().uiState.value.rows.single { it.id == Sample.friends }

        assertEquals(listOf("Theo", "Maya", "Nora"), friends.online)
        assertFalse(Sample.ME_NAME in friends.online)
    }

    @Test
    fun aRoomWithNobodyOnlineHasAnEmptyList() = runTestOnMain {
        assertEquals(emptyList(), list().uiState.value.rows.single { it.id == Sample.oldCrew }.online)
    }
}
