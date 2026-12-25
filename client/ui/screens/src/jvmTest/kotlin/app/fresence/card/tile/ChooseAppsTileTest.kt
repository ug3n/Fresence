package app.fresence.card.tile

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.rememberAppsPrompt
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.platform.InstalledApps
import app.fresence.ui.settings.HideState
import app.fresence.ui.settings.ShownAppsSheet
import fresence.content.v1.Form
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private const val PROMPT_LINE = "Friends see only the apps you choose"

@OptIn(ExperimentalTestApi::class)
class ChooseAppsTileTest : MainClockTest() {
    private val now = Instant.parse("2026-11-30T12:00:00Z")
    private val app = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 2), form = Form.FORM_TEXT, source = "app")
    private val status = tile(WidgetKind.MEASURE, Place(col = 2, row = 0, cols = 1, rows = 1), source = "status")

    @Test
    fun anOwnAppTileWithNoChosenAppsAsksToChooseThem() {
        val tiles = listOf(app, status).views().visibleTiles(GridKind.DETAIL, asksApps = true)

        assertEquals(listOf(true), tiles.map { it.asksApps })
    }

    @Test
    fun friendsDoNotSeeAnAppTileWithNoApps() {
        assertEquals(emptyList(), listOf(app).views().visibleTiles(GridKind.DETAIL))
    }

    @Test
    fun missingUsageAccessIsAskedBeforeTheApps() {
        val tile = listOf(app).views().visibleTiles(GridKind.DETAIL, setOf(Access.USAGE), asksApps = true).single()

        assertEquals(Access.USAGE, tile.access)
    }

    @Test
    fun tappingChooseAppsOpensTheAppsSheetAndAChosenAppEndsThePrompt() = runOnMainClock {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val platform = object : BarePlatform() {
            override val installedApps = object : InstalledApps {
                override suspend fun list() = listOf(InstalledApp("com.strava", "Strava", icon = null))
            }
        }
        setContent {
            var choosing by rememberSaveable { mutableStateOf(false) }
            val access = rememberAppsPrompt(AccessState.None, agent) { choosing = true }
            TileTime(now) {
                WithRunner {
                    MaterialTheme {
                        CardGrid(listOf(app).views(), GridKind.DETAIL, null, null, access = access)
                        if (choosing) ShownAppsSheet(remember { closing(HideState(agent)) }, platform, onClose = { choosing = false })
                    }
                }
            }
        }

        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText(PROMPT_LINE) }
        onNodeWithText("Choose").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Strava") }
        onNodeWithText("Strava").performClick()

        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.config.shown_apps.isNotEmpty() }
        assertEquals(listOf("com.strava"), agent.model.value.config.shown_apps)
        waitUntil(timeoutMillis = UI_WAIT_MS) { !showsText(PROMPT_LINE) }
    }
}
