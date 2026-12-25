package app.fresence.card.tile

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.ui.app.HomeRoute
import app.fresence.ui.app.PAGE_POSITION_THRESHOLD
import app.fresence.ui.app.PageHost
import app.fresence.ui.app.PageStack
import app.fresence.ui.app.TileTime
import app.fresence.uikit.FrameCount
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.captureToImage
import app.fresence.uikit.framesRequested
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val VIEWPORT_DP = 200
private const val FOLD_DP = 1000
private const val SCROLL_PX = 5000f
private const val MOTION_SETTLE_MS = 1000L
private const val CLOSING_SHARE = 0.1f
private const val STILL_ROOM_MS = 6000L
private const val IDLE_WINDOW_MS = 1000L
private const val BETWEEN_METERS_MS = 330L

@OptIn(ExperimentalTestApi::class)
class OffScreenMotionTest {
    private val animatedTiles = CopyOnWriteArrayList<String?>()
    private val marks = FrameMarks { key, value -> if (key == FrameCount.ANIMATED_TILES.key) animatedTiles += value }
    private val vinyl = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = 2, rows = 2), form = Form.FORM_VINYL)
    private val track = elements { media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Song")) }

    private fun ComposeUiTest.showBelowTheFold(tile: @Composable () -> Unit): ScrollState {
        val scroll = ScrollState(0)
        mainClock.autoAdvance = false
        setContent {
            TileTime(Instant.parse("2026-10-01T12:00:00Z"), LocalFrameMarks provides marks) {
                MaterialTheme {
                    Column(Modifier.size(VIEWPORT_DP.dp).verticalScroll(scroll)) {
                        Spacer(Modifier.height(FOLD_DP.dp))
                        tile()
                    }
                }
            }
        }
        return scroll
    }

    private fun ComposeUiTest.assertMovesOnlyOnScreen(scroll: ScrollState) {
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
        assertEquals("0", animatedTiles.last(), "below the fold nothing moves")

        runOnIdle { scroll.dispatchRawDelta(SCROLL_PX) }
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
        assertEquals("1", animatedTiles.last(), "on screen it moves")

        runOnIdle { scroll.dispatchRawDelta(-SCROLL_PX) }
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
        assertEquals("0", animatedTiles.last(), "scrolled away it stops again")
    }

    @Test
    fun vinylSpinsOnlyOnScreen() = runComposeUiTest {
        val scroll = showBelowTheFold { WidgetTile(shown(vinyl, track), null, null, dimmed = false, Modifier.size(120.dp), live = true) }
        assertMovesOnlyOnScreen(scroll)
    }

    @Test
    fun twoMetersComposedAtDifferentTimesDrawTheirWavesInStep() = runComposeUiTest {
        var meters by mutableIntStateOf(1)
        mainClock.autoAdvance = false
        setContent {
            Column {
                for (meter in 0 until meters) {
                    LinearMeter({ 0.5f }, wavy = true, Modifier.width(100.dp).testTag("meter $meter"), color = Color.Black)
                }
            }
        }
        mainClock.advanceTimeBy(BETWEEN_METERS_MS)
        meters = 2
        mainClock.advanceTimeBy(MOTION_SETTLE_MS * 3)
        val (first, later) = List(2) { onNodeWithTag("meter $it").captureToImage().toPixelMap() }
        val crests = (0 until first.width).map { x -> (0 until first.height).indexOfFirst { y -> first[x, y].alpha > 0.5f } }
        assertTrue(crests.distinct().size > 2, "the first meter draws no wave: $crests")
        val apart = (0 until first.width).sumOf { x -> (0 until first.height).count { y -> first[x, y] != later[x, y] } }
        assertEquals(0, apart, "pixels differ between the two meters")
    }

    private fun ComposeUiTest.showVinylInAPage() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        mainClock.autoAdvance = false
        setContent {
            TileTime(Instant.parse("2026-10-01T12:00:00Z"), LocalFrameMarks provides marks) {
                MaterialTheme {
                    PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) {
                        Box(Modifier.fillMaxSize().testTag("room")) {
                            WidgetTile(shown(vinyl, track), null, null, dimmed = false, Modifier.size(120.dp), live = true)
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
    }

    @Test
    fun theDiscKeepsAnimatingForeverInAStillRoom() = runComposeUiTest {
        showVinylInAPage()
        assertEquals("1", animatedTiles.last(), "the disc does not spin in a room that was just opened")

        mainClock.advanceTimeBy(STILL_ROOM_MS)
        assertEquals("0", animatedTiles.last(), "the disc still spins in a room nobody has touched for ${STILL_ROOM_MS / 1000} s")
        assertEquals(0, framesRequested(IDLE_WINDOW_MS), "a still room keeps requesting frames")
    }

    @Test
    fun theDiscSpinsAgainOnTheNextTouchAndRestsAfterIt() = runComposeUiTest {
        showVinylInAPage()
        mainClock.advanceTimeBy(STILL_ROOM_MS)
        assertEquals("0", animatedTiles.last())

        onNodeWithTag("room").performTouchInput { click(center) }
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
        assertEquals("1", animatedTiles.last(), "the disc did not resume on a touch")

        mainClock.advanceTimeBy(STILL_ROOM_MS)
        assertEquals("0", animatedTiles.last(), "the disc did not rest after the touch")
    }

    @Test
    fun theDiscKeepsSpinningInAStillRoomWhenTheLimitIsAlways() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        mainClock.autoAdvance = false
        setContent {
            TileTime(Instant.parse("2026-10-01T12:00:00Z"), LocalFrameMarks provides marks, LocalAnimationLimit provides null) {
                MaterialTheme {
                    PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) {
                        WidgetTile(shown(vinyl, track), null, null, dimmed = false, Modifier.size(120.dp), live = true)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(MOTION_SETTLE_MS + STILL_ROOM_MS)
        assertEquals("1", animatedTiles.last(), "the disc rests although motion is set to always")
    }

    @Test
    fun wavyProgressMovesOnlyOnScreen() = runComposeUiTest {
        val scroll = showBelowTheFold { LinearMeter({ 0.5f }, wavy = true, Modifier.width(100.dp)) }
        assertMovesOnlyOnScreen(scroll)
    }

    @Test
    fun aClipInAClosingSectionKeepsPlayingWhileTheSectionClipsItAndStopsWhenTheCloseEnds() = runComposeUiTest {
        val start = Instant.parse("2026-10-01T12:00:00Z")
        val clip = clipOf("closing", start + 1.hours)
        val widget = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2))
        val shown = mutableFloatStateOf(1f)
        var closing by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, LocalFrameMarks provides marks, *LocalCardAmbient providesWithMedia CardAmbient(FakeClipDecoder())) {
                MaterialTheme {
                    Box(
                        Modifier.clipToBounds().layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, (placeable.height * shown.floatValue).roundToInt()) { placeable.placeRelative(0, 0) }
                        },
                    ) {
                        CompositionLocalProvider(LocalTilesClosing provides { closing }) {
                            CardGrid(listOf(widget).views(elements { clip(clip) }), GridKind.DETAIL, null, "closing.mp4")
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
        assertEquals("1", animatedTiles.last(), "the clip does not play in the open section")

        closing = true
        shown.floatValue = CLOSING_SHARE
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
        assertEquals("1", animatedTiles.last(), "the clip stopped while its section was still closing")

        closing = false
        mainClock.advanceTimeBy(MOTION_SETTLE_MS)
        assertEquals("0", animatedTiles.last(), "the clip plays on in the closed section")
    }
}
