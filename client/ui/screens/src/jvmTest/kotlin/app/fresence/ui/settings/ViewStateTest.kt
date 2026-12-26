package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.local.v1.OwnQuickAction
import fresence.local.v1.QuickActions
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
    fun quickActionsAreOffUntilChosenAndEachChoiceKeepsTheOther() = runTestOnMain {
        val state = state()
        assertEquals(QuickActions(), state.ui.view.quick)

        view(state) { setQuickOwn(OwnQuickAction.OWN_QUICK_ACTION_EDIT) }
        val both = view(state) { setQuickSticker(true) }

        assertEquals(QuickActions(OwnQuickAction.OWN_QUICK_ACTION_EDIT, sticker = true), both.quick)
        assertEquals(both.quick, agent.model.value.config.quick_actions)
    }

    @Test
    fun deviceSettingsStayOffTheAccount() = runTestOnMain {
        val state = state()
        val content = agent.model.value.me!!.content

        view(state) { setSeason(false) }
        view(state) { setQuickOwn(OwnQuickAction.OWN_QUICK_ACTION_HIDE) }

        assertEquals(content, agent.model.value.me!!.content)
    }
}
