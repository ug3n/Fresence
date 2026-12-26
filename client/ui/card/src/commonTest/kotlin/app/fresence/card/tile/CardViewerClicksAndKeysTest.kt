package app.fresence.card.tile

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.media.MediaHost
import app.fresence.media.ViewerPhase
import fresence.content.v1.Clip
import fresence.content.v1.Photo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class CardViewerClicksAndKeysTest {
    private val photos = listOf("a", "b").map { SeriesItem.Shot(it, Photo(), "$it.jpg") }
    private val clips = listOf("a", "b").map { SeriesItem.Reel(ClipPost(it, Clip()), "$it.mp4") }

    private class Stage(private val test: TestScope, items: List<SeriesItem>, inCard: Boolean) {
        private val clock = BroadcastFrameClock()
        private val scope = test.backgroundScope + clock
        private val screen = MediaScreen(scope)
        val viewer = MediaViewerState(0, ViewerPhase.Open(0), scope, { items }, 0f, screen, if (inCard) CardMediaPlace() else null)
            .also { screen.register(it) }
        val playback = SeriesPlayback(
            "a",
            { 0 },
            { items.size },
            items.first() is SeriesItem.Reel,
            { true },
            { viewer.showFullScreen(it) },
            { false },
        ) {}.also { it.length = 60.seconds }
        val actions = StageActions(
            host = MediaHost(),
            playback = { playback },
            pager = viewer.pager,
            fling = null,
            scope = scope,
            viewer = viewer,
            canFullscreen = true,
            fullscreen = true,
            flyingBack = { viewer.flyingBack },
            flyingOpen = { false },
            close = {},
            onToggle = {},
        )
        val open: Boolean get() = viewer.phase.showing

        fun zoomIn() = viewer.zoom.transform(2f, Offset.Zero, Offset(50f, 50f), Rect(0f, 0f, 100f, 100f))

        fun key(key: Key, shift: Boolean = false) = actions.key(key, shift)

        fun rest() {
            repeat(FRAMES) {
                test.runCurrent()
                clock.sendFrame(it * FRAME_NANOS)
            }
            test.runCurrent()
        }
    }

    @Test
    fun aClickClosesAPhotoInACardAndSpaceDoesNot() = runTest {
        val stage = Stage(this, photos, inCard = true)

        stage.key(Key.Spacebar)
        assertTrue(stage.open)

        stage.actions.tap()
        assertFalse(stage.open)
    }

    @Test
    fun aZoomedPhotoInACardZoomsOutBeforeAClickClosesIt() = runTest {
        val stage = Stage(this, photos, inCard = true)
        stage.zoomIn()

        stage.actions.tap()
        stage.actions.tap()
        assertTrue(stage.open)

        stage.rest()
        assertFalse(stage.viewer.zoom.zoomed)
        assertTrue(stage.open)

        stage.actions.tap()
        assertFalse(stage.open)
    }

    @Test
    fun escapeInACardZoomsAClipOutBeforeClosingIt() = runTest {
        val stage = Stage(this, clips, inCard = true)
        stage.zoomIn()

        stage.key(Key.Escape)
        stage.rest()
        assertFalse(stage.viewer.zoom.zoomed)
        assertTrue(stage.open)

        stage.key(Key.Escape)
        assertFalse(stage.open)
    }

    @Test
    fun aClickAndSpacePauseAZoomedClipInACard() = runTest {
        val stage = Stage(this, clips, inCard = true)
        stage.zoomIn()

        stage.actions.tap()
        assertTrue(stage.playback.paused)
        stage.key(Key.Spacebar)
        assertFalse(stage.playback.paused)

        assertTrue(stage.viewer.zoom.zoomed)
        assertTrue(stage.open)
    }

    @Test
    fun arrowsSeekASingleClipInACardWhileItPlays() = runTest {
        val stage = Stage(this, clips.take(1), inCard = true)

        stage.key(Key.DirectionRight)
        stage.key(Key.DirectionRight)
        stage.key(Key.DirectionLeft)

        assertEquals(5.seconds, stage.playback.position)
    }

    @Test
    fun arrowsFlipAPausedClipSeriesInACardAndShiftArrowSeeks() = runTest {
        val stage = Stage(this, clips, inCard = true)
        stage.actions.tap()

        stage.key(Key.DirectionRight, shift = true)
        assertEquals(5.seconds, stage.playback.position)
        assertEquals(0, stage.viewer.heading)

        stage.key(Key.DirectionRight)
        assertEquals(5.seconds, stage.playback.position)
        assertEquals(1, stage.viewer.heading)
    }

    @Test
    fun aSecondClickOnAPhotoIsADoubleTapOnlyOutsideACard() = runTest {
        assertFalse(Stage(this, photos, inCard = true).actions.takesDoubleTap())
        assertTrue(Stage(this, photos, inCard = false).actions.takesDoubleTap())
    }

    @Test
    fun outsideACardAClickKeepsAPhotoOpenAndEscapeClosesItZoomed() = runTest {
        val stage = Stage(this, photos, inCard = false)
        stage.zoomIn()

        stage.actions.tap()
        stage.key(Key.Spacebar)
        assertTrue(stage.open)
        assertTrue(stage.viewer.zoom.zoomed)

        stage.key(Key.Escape)
        assertFalse(stage.open)
    }

    @Test
    fun outsideACardArrowsSeekAPausedClipSeries() = runTest {
        val stage = Stage(this, clips, inCard = false)
        stage.actions.tap()

        stage.key(Key.DirectionRight)

        assertEquals<Duration>(5.seconds, stage.playback.position)
        assertEquals(0, stage.viewer.heading)
    }

    private companion object {
        const val FRAMES = 300
        const val FRAME_NANOS = 16_000_000L
    }
}
