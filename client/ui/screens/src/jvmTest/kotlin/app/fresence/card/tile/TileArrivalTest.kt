package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Form
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val LOST_MS = 96L
private const val LOSSES = 3
private const val FRAMES_AFTER = 20

@OptIn(ExperimentalTestApi::class)
class TileArrivalTest {
    private val now = Instant.parse("2026-10-03T12:00:00Z")
    private val views = listOf(
        tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 1), form = Form.FORM_TEXT, source = "a"),
        tile(WidgetKind.MEASURE, Place(col = 2, row = 0, cols = 2, rows = 1), form = Form.FORM_TEXT, source = "b"),
    ).views(
        elements {
            text("a", "Alpha")
            text("b", "Beta")
        },
    )
    private val hidden = mutableStateOf(emptySet<String>())

    private fun ComposeUiTest.show() = setContent {
        TileTime(now) {
            MaterialTheme {
                CardGrid(views, GridKind.DETAIL, null, null, Modifier.width(336.dp), visibility = { _, view ->
                    if (view.widget.measure?.ref?.element in hidden.value) Visibility.HIDDEN else Visibility.SHOWN
                })
            }
        }
    }

    private fun ComposeUiTest.width(text: String) = onNodeWithText(text).getBoundsInRoot().let { it.right - it.left }

    @Test
    fun aTileThatStopsShowingFadesInsteadOfVanishingInOneFrame() = runComposeUiTest {
        show()
        waitForIdle()
        mainClock.autoAdvance = false
        hidden.value = setOf("b")
        mainClock.advanceTimeBy(Motion.ChangeHoldMs + 48)
        onNodeWithText("Beta").assertExists()
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("Beta").assertDoesNotExist()
    }

    @Test
    fun lastTileLeavingFadesInsteadOfCuttingTheGrid() = runComposeUiTest {
        hidden.value = setOf("b")
        val lone = listOf(views.first())
        setContent {
            TileTime(now) {
                MaterialTheme {
                    CardGrid(lone, GridKind.DETAIL, null, null, Modifier.width(336.dp), visibility = { _, view ->
                        if (view.widget.measure?.ref?.element in hidden.value) Visibility.HIDDEN else Visibility.SHOWN
                    })
                }
            }
        }
        waitForIdle()
        onNodeWithText("Alpha").assertExists()
        mainClock.autoAdvance = false
        hidden.value = setOf("a", "b")
        mainClock.advanceTimeBy(Motion.ChangeHoldMs + 48)
        onNodeWithText("Alpha").assertExists()
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("Alpha").assertDoesNotExist()
    }

    @Test
    fun aTileWhoseReadingIsLostForAMomentStaysInItsCell() = runComposeUiTest {
        show()
        waitForIdle()
        val settled = onNodeWithText("Beta").getBoundsInRoot()
        mainClock.autoAdvance = false
        repeat(LOSSES) {
            hidden.value = setOf("b")
            mainClock.advanceTimeBy(LOST_MS)
            hidden.value = emptySet()
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
        }
        repeat(FRAMES_AFTER) {
            mainClock.advanceTimeByFrame()
            assertEquals(settled, onNodeWithText("Beta").getBoundsInRoot(), "frame $it after the reading came back")
        }
    }

    @Test
    fun aCardOfANewWidthHasItsFullHeightAtOnce() = runComposeUiTest {
        val width = mutableStateOf(336.dp)
        setContent { TileTime(now) { MaterialTheme { CardGrid(views, GridKind.DETAIL, null, null, Modifier.testTag("grid").width(width.value)) } } }
        waitForIdle()
        mainClock.autoAdvance = false
        width.value = 400.dp
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val early = onNodeWithTag("grid").getBoundsInRoot()
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(onNodeWithTag("grid").getBoundsInRoot(), early)
    }

    @Test
    fun aTileThatStartsShowingGrowsInsteadOfPoppingIn() = runComposeUiTest {
        hidden.value = setOf("b")
        show()
        waitForIdle()
        mainClock.autoAdvance = false
        hidden.value = emptySet()
        mainClock.advanceTimeBy(32)
        val early = width("Beta")
        mainClock.autoAdvance = true
        waitForIdle()
        val settled = width("Beta")
        assertTrue(early < settled * 0.95f, "arriving width $early, settled $settled")
    }
}
