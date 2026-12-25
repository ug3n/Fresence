package app.fresence.ui.season

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.AppIcons
import app.fresence.ui.settings.ViewPage
import app.fresence.ui.settings.ViewState
import fresence.local.v1.Config
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val IN_SEASON = LocalDate(2026, 12, 15)
private val AFTER_SEASON = LocalDate(2027, 2, 15)
private const val THIS_SEASON = "new_year-2026"

private class FakeIcons(icon: AppIcon) : AppIcons {
    val selected = mutableListOf<AppIcon>()
    override val current = mutableStateOf(icon)

    override suspend fun preview(icon: AppIcon): ImageBitmap? = null

    override fun select(icon: AppIcon) {
        selected += icon
        current.value = icon
    }
}

@OptIn(ExperimentalTestApi::class)
class SeasonIconTest : MainClockTest() {
    @Test
    fun ringsBecomeWreathInTheSeason() {
        val (icons, config) = start(IN_SEASON, AppIcon.RINGS, Config())
        assertEquals(AppIcon.WREATH, icons.current.value)
        assertEquals(THIS_SEASON, config.season_icon)
    }

    @Test
    fun aPickedGhostStaysInTheSeason() {
        val (icons, config) = start(IN_SEASON, AppIcon.GHOST, Config())
        assertEquals(emptyList(), icons.selected)
        assertEquals(THIS_SEASON, config.season_icon)
    }

    @Test
    fun ringsPickedInTheSeasonStayRings() {
        val (icons, _) = start(IN_SEASON, AppIcon.RINGS, Config(season_icon = THIS_SEASON))
        assertEquals(emptyList(), icons.selected)
    }

    @Test
    fun wreathGoesBackToRingsAfterTheSeason() {
        val (icons, config) = start(AFTER_SEASON, AppIcon.WREATH, Config(season_icon = THIS_SEASON))
        assertEquals(listOf(AppIcon.RINGS), icons.selected)
        assertEquals(THIS_SEASON, config.season_icon, "the pass does not repeat after the season")
    }

    @Test
    fun seasonOffRestoresRings() {
        val (icons, _) = start(IN_SEASON, AppIcon.WREATH, Config(season_icon = THIS_SEASON, season_off = true))
        assertEquals(listOf(AppIcon.RINGS), icons.selected)
    }

    @Test
    fun holidayLookBackOnInTheSeasonBringsTheWreathBack() {
        val (icons, config) = start(IN_SEASON, AppIcon.WREATH, Config(season_icon = THIS_SEASON, season_off = true)) { agent ->
            agent.editConfig { it.copy(season_off = false) }
        }
        assertEquals(listOf(AppIcon.RINGS, AppIcon.WREATH), icons.selected)
        assertEquals(THIS_SEASON, config.season_icon)
    }

    @Test
    fun theGhostStaysAfterTheSeason() {
        val (icons, _) = start(AFTER_SEASON, AppIcon.GHOST, Config(season_icon = THIS_SEASON))
        assertEquals(emptyList(), icons.selected)
    }

    @Test
    fun theIconRowDropsTheWreathWhenHolidayLookTurnsItBackToRings() = runEagerOnMainClock {
        val icons = FakeIcons(AppIcon.WREATH)
        val platform = object : BarePlatform() {
            override val appIcons: AppIcons = icons
        }
        var season by mutableStateOf<Season?>(Season.NEW_YEAR)
        setContent {
            val state = remember { closing(ViewState(OnboardingAgent(DemoClock()))) }
            CompositionLocalProvider(LocalSeason provides season) { ViewPage(state, platform, onBack = {}) }
        }
        onNodeWithText("Wreath").assertExists()
        season = null
        icons.select(AppIcon.RINGS)
        waitForIdle()
        onNodeWithText("Wreath").assertDoesNotExist()
    }

    private fun start(date: LocalDate, icon: AppIcon, config: Config, then: (suspend (OnboardingAgent) -> Unit)? = null): Pair<FakeIcons, Config> {
        val icons = FakeIcons(icon)
        val agent = OnboardingAgent(DemoClock(), config)
        runEagerOnMainClock {
            val platform = object : BarePlatform() {
                override val seasonDate: LocalDate? = date
                override val appIcons: AppIcons = icons
            }
            setContent {
                val actions = rememberCoroutineScope()
                val state = remember { AppState(agent, "test", actions) {} }
                TestShell(state, platform, actions, computer = false)
            }
            waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null }
            waitForIdle()
            then?.let { step ->
                runBlocking { step(agent) }
                waitForIdle()
            }
        }
        return icons to agent.model.value.config
    }
}
