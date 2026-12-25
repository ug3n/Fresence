package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.ui.app.TileTime
import app.fresence.ui.room.composedFrames
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class TileOpenFramesTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val photos = listOf(shot("a", 20, start), shot("b", 10, start), shot("c", 5, start))

    @Test
    fun aTileOpenedInAScrolledCardMovesItUpwardsInSmallStepsFromTheFirstFrame() = runSkikoComposeUiTest(PhoneWindow) {
        val widget = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2))
        setContent {
            TileTime(start) {
                MaterialTheme {
                    val scroll = rememberScrollState()
                    WithFullScreen(true) {
                        Column(Modifier.cardList(scroll).fillMaxSize().verticalScroll(scroll)) {
                            Spacer(Modifier.height(300.dp))
                            Box(Modifier.testTag("card").width(336.dp)) {
                                CardGrid(
                                    listOf(widget).views(elements { photo(photos.last().photo) }),
                                    GridKind.DETAIL,
                                    photos.last().file,
                                    null,
                                    series = TileSeries(photos, emptySet()),
                                )
                            }
                            Spacer(Modifier.height(600.dp))
                        }
                    }
                }
            }
        }
        waitForIdle()
        val card = onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        mainClock.autoAdvance = false
        val bounds = mutableListOf<Rect>()
        composedFrames(OPEN_FRAMES, stepMs = 8) {
            if (it == 0) onRoot().performTouchInput { click(Offset(card.left + 40f, TAP_AT)) }
            bounds += onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        }
        val tops = bounds.map { it.top }
        val steps = tops.zipWithNext { a, b -> a - b }
        assertTrue(steps.all { it >= 0f }, "the card moved down while the tile opened: tops $tops")
        assertTrue(steps.all { it <= MAX_STEP_PX }, "the card jumped more than $MAX_STEP_PX px in a frame: steps $steps")
        val bottoms = bounds.map { it.bottom }
        assertTrue(bottoms.all { abs(it - bottoms.first()) <= BOTTOM_SLACK_PX }, "the card's lower edge moved while the tile opened: $bottoms")
    }

    private companion object {
        const val OPEN_FRAMES = 14
        const val TAP_AT = 440f
        const val MAX_STEP_PX = 30f
        const val BOTTOM_SLACK_PX = 2f
    }
}
