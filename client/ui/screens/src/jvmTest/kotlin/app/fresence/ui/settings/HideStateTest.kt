package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.platform.InstalledApp
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Widget
import fresence.local.v1.Config
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HideStateTest : MainClockTest() {
    private val agent = SampleAgent(DemoClock())

    private fun TestScope.state() = closing(HideState(agent)).also { runCurrent() }

    private fun TestScope.hide(state: HideState, block: HideState.() -> Unit) {
        state.block()
        runCurrent()
    }

    private val content get() = assertNotNull(agent.model.value.me).content

    @Test
    fun theStartingViewIsTheAccountsHideSettings() = runTestOnMain {
        val view = state().ui.view

        assertEquals(listOf("Settings"), view.apps)
        assertEquals(emptyList(), view.rules)
    }

    @Test
    fun aRuleIsTrimmedAndAnExistingOneInAnotherCaseIsNotAddedTwice() = runTestOnMain {
        val state = state()

        hide(state) { addRule("  Payroll ") }
        hide(state) { addRule("payroll") }
        hide(state) { addRule("   ") }

        assertEquals(listOf("Payroll"), content.hide?.rules)
        assertEquals(listOf("Payroll"), state.ui.view.rules)
    }

    @Test
    fun switchingAKnownPlayerOffAndAnotherAppOnStaysOnThisDevice() = runTestOnMain {
        val state = state()
        val spotify = InstalledApp("com.spotify.music", "Spotify", icon = null)
        val podcasts = InstalledApp("com.example.podcasts", "Podcasts", icon = null)

        hide(state) { setPlayers(listOf(spotify.id), false) }
        hide(state) { setPlayers(listOf(podcasts.id), true) }
        hide(state) { setShownApps(listOf("com.strava"), true) }

        val config = agent.model.value.config
        assertEquals(listOf(spotify.id), config.players_off)
        assertTrue(podcasts.id in config.players)
        assertEquals(listOf("com.strava"), config.shown_apps)
        assertFalse(state.ui.view.sharesPlayer(spotify))
        assertTrue(state.ui.view.sharesPlayer(podcasts))
        assertNull(content.hide?.apps?.firstOrNull { it == "com.strava" })
    }

    @Test
    fun aReadingIsListedWhileATileOfTheCardShowsIt() = runTestOnMain {
        val state = state()

        showOnly("cpu", "steps")
        assertEquals(listOf("cpu"), state.ui.view.readings.map { it.id })

        showOnly()
        assertEquals(emptyList(), state.ui.view.readings)
    }

    @Test
    fun musicAndTheOpenAppAreOnTheCardOnlyWithTheirTiles() = runTestOnMain {
        val state = state()

        showOnly("media", "app")
        assertTrue(state.ui.view.musicOnCard)
        assertTrue(state.ui.view.appOnCard)
        assertEquals(emptyList(), state.ui.view.readings)

        showOnly("cpu")
        assertFalse(state.ui.view.musicOnCard)
        assertFalse(state.ui.view.appOnCard)
    }

    private suspend fun TestScope.showOnly(vararg sources: String) {
        val tiles = sources.map { Widget(measure = MeasureTile(ref = ElementRef(element = it))) }
        agent.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(row = tiles)), room_cards = emptyMap()) }
        runCurrent()
    }

    @Test
    fun removingTheLastThingLeavesNoHideSettings() = runTestOnMain {
        val state = state()

        hide(state) { setApps(listOf("Settings"), false) }

        assertNull(content.hide)
        assertEquals(emptyList(), state.ui.view.apps)
    }

    @Test
    fun selectingAllAppsHidesEachOfThemOnce() = runTestOnMain {
        val state = state()

        hide(state) { setApps(listOf("Settings", "Mail", "Chat"), true) }

        assertEquals(listOf("Settings", "Mail", "Chat").sorted(), state.ui.view.apps.sorted())
        assertEquals(3, state.ui.view.apps.size)
    }

    @Test
    fun detectingDoNotDisturbIsAThisDeviceSetting() = runTestOnMain {
        val state = state()
        val before = content

        hide(state) { setDetectDnd(false) }
        assertFalse(state.ui.view.detectDnd)
        hide(state) { setDetectDnd(true) }

        assertTrue(state.ui.view.detectDnd)
        assertEquals(true, agent.model.value.config.detect_dnd)
        assertEquals(before, content)
    }

    @Test
    fun aFreshConfigDetectsDoNotDisturbAndAnExplicitOffSticks() = runTestOnMain {
        agent.editConfig { Config() }
        val state = state()

        assertTrue(state.ui.view.detectDnd)

        hide(state) { setDetectDnd(false) }

        assertFalse(state.ui.view.detectDnd)
        assertEquals(false, agent.model.value.config.detect_dnd)
    }
}
