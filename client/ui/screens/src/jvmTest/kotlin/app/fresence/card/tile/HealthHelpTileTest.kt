package app.fresence.card.tile

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class HealthHelpTileTest {
    private val now = Instant.parse("2026-10-17T12:00:00Z")
    private val steps = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 2), form = Form.FORM_RING, source = STEPS_SOURCE)
    private val sleep = tile(WidgetKind.MEASURE, Place(col = 2, row = 0, cols = 1, rows = 1), form = Form.FORM_RING, source = SLEEP_SOURCE)
    private val status = tile(WidgetKind.MEASURE, Place(col = 3, row = 0, cols = 1, rows = 1), source = "status")
    private val widgets = listOf(steps, sleep, status)

    @Test
    fun ownCardShowsEmptyHealthTilesWithAnExplanation() {
        val tiles = widgets.views().visibleTiles(GridKind.DETAIL, explainsHealth = true)

        assertEquals(listOf(STEPS_SOURCE, SLEEP_SOURCE), tiles.map { widgets[it.index].source })
        assertTrue(tiles.all { it.explained })
    }

    @Test
    fun friendsDoNotSeeEmptyHealthTiles() {
        assertEquals(emptyList(), widgets.views().visibleTiles(GridKind.DETAIL))
    }

    @Test
    fun healthTilesWithDataAreNotExplained() {
        val state = elements { fraction(STEPS_SOURCE, "6412", 0.64) }

        val tiles = widgets.views(state).visibleTiles(GridKind.DETAIL, explainsHealth = true)

        assertEquals(listOf(false, true), tiles.map { it.explained })
    }

    @Test
    fun tappingTheExplainedTileOpensTheHelp() = runComposeUiTest {
        var opened = 0
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(listOf(steps).views(), GridKind.DETAIL, null, null, access = AccessState.None.explaining { opened++ }) }
            }
        }

        onNodeWithText("Details").performClick()

        assertEquals(1, opened)
    }
}
