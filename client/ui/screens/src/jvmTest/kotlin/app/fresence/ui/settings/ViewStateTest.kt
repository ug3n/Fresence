package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewStateTest : MainClockTest() {
    private val agent = SampleAgent(DemoClock())

    private fun TestScope.state() = closing(ViewState(agent)).also { runCurrent() }

    private fun TestScope.view(state: ViewState, block: ViewState.() -> Unit): ViewView {
        state.block()
        runCurrent()
        return state.ui.view
    }

    @Test
    fun theHolidaySwitchWritesTheDeviceConfigAndIsReadBack() = runTestOnMain {
        val state = state()

        val off = view(state) { setSeason(false) }

        assertFalse(off.season)
        assertEquals(true, agent.model.value.config.season_off)

        val on = view(state) { setSeason(true) }

        assertTrue(on.season)
    }

    @Test
    fun theCatSwitchIsReadBackAndKeepsThePastVisits() = runTestOnMain {
        val state = state()
        val visits = agent.model.value.config.room_cat!!.visits

        assertFalse(view(state) { setCat(false) }.cat)
        assertEquals(visits, agent.model.value.config.room_cat!!.visits)

        assertTrue(view(state) { setCat(true) }.cat)
    }

    @Test
    fun deviceSettingsStayOffTheAccount() = runTestOnMain {
        val state = state()
        val content = agent.model.value.me!!.content

        view(state) { setSeason(false) }

        assertEquals(content, agent.model.value.me!!.content)
    }
}
