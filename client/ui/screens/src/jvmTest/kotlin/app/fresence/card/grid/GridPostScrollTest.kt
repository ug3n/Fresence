package app.fresence.card.grid

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.PhoneWindow
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.clipOf
import app.fresence.card.tile.elements
import app.fresence.card.tile.photoOf
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.shown
import app.fresence.card.tile.tile
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val ABOVE = 400
private const val PAST_GRID_TOP = 40
private const val FLIGHT_FRAMES = 2

@OptIn(ExperimentalTestApi::class)
class GridPostScrollTest {
    private val now = Instant.parse("2026-10-10T12:00:00Z")
    private val photos = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 4, rows = 2))
    private val clips = tile(WidgetKind.CLIPS, Place(col = 0, row = 2, cols = 4, rows = 2))
    private val onlyPhoto = elements { photo(photoOf("a", now + 1.hours)) }
    private val withClip = elements {
        photo(photoOf("a", now + 1.hours))
        clip(clipOf("b", now + 1.hours))
    }
    private var views by mutableStateOf(listOf(shown(photos, onlyPhoto), WidgetView(clips, WidgetState.Absent, null)))
    private lateinit var scroll: ScrollState

    @Test
    fun aPostArrivingUnderAnOpenTileDoesNotMoveTheList() = runSkikoComposeUiTest(PhoneWindow) {
        openPhoto()
        val before = scroll.value
        deliverClip()
        settle()
        assertEquals(before, scroll.value, "the list moved under the open tile")
    }

    @Test
    fun aPostArrivingAfterScrollingAwayFromAClosingTileDoesNotJumpTheListBack() = runSkikoComposeUiTest(PhoneWindow) {
        openPhoto()
        mainClock.autoAdvance = false
        val opened = scroll.value
        onNodeWithTag(VIEWER_CLOSE).performClick()
        repeat(FLIGHT_FRAMES) { mainClock.advanceTimeByFrame() }
        onRoot().performTouchInput { swipeUp(durationMillis = 50) }
        repeat(FLIGHT_FRAMES) { mainClock.advanceTimeByFrame() }
        val away = scroll.value
        assertTrue(away > opened, "the swipe did not scroll the list: $opened to $away")
        deliverClip()
        repeat(FLIGHT_FRAMES * 3) { mainClock.advanceTimeByFrame() }
        mainClock.autoAdvance = true
        settle()
        assertTrue(scroll.value >= away, "the list jumped back from $away to ${scroll.value}")
    }

    private fun deliverClip() {
        views = listOf(shown(photos, withClip), shown(clips, withClip))
    }

    private fun ComposeUiTest.openPhoto() {
        setContent {
            TileTime(now, *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme {
                    MediaScreenLayout {
                        scroll = rememberScrollState(ABOVE + PAST_GRID_TOP)
                        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                            Spacer(Modifier.height(ABOVE.dp))
                            CardGrid(views, GridKind.DETAIL, "a.jpg", "b.mp4")
                            Spacer(Modifier.height((ABOVE * 4).dp))
                        }
                    }
                }
            }
        }
        settle()
        onNodeWithContentDescription("Photo").performClick()
        settle()
        onNodeWithTag(VIEWER_CLOSE).assertExists()
    }

    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }
}
