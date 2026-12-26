package app.fresence.card.media.unfold

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.Registers
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileSeries
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Photo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val WIDTH = 400
private const val PILL = 28
private const val ROW_AND_GAP = 68
private const val FRAME = 16L
private const val SLIDE_FRAMES = 40
private const val SCREEN = "screen"

@OptIn(ExperimentalTestApi::class)
class CardMediaPanelTest {
    private val square = shot("square", 400, 400)
    private val tall = shot("tall", 400, 800)
    private val wide = shot("wide", 400, 200)
    private val place = CardMediaPlace()
    private var asked by mutableStateOf(true)
    private var viewing: MediaViewing? = null
    private var screen: MediaScreen? = null

    private fun shot(id: String, width: Int, height: Int) = SeriesItem.Shot(id, Photo(width = width, height = height), "$id.jpg")

    private fun ComposeUiTest.open(vararg posts: SeriesItem) {
        val series = TileSeries(posts.toList(), emptySet(), place = place)
        setContent {
            MaterialTheme {
                MediaScreenLayout(Modifier.size(1000.dp, 1200.dp).testTag(SCREEN)) {
                    screen = LocalMediaScreen.current
                    viewing = if (asked) rememberMediaViewing(series, 0, DpSize(PILL.dp, PILL.dp), onDismiss = { asked = false }) else null
                    viewing?.Registers()
                    Column(Modifier.width(WIDTH.dp)) {
                        Box(Modifier.size(PILL.dp)) { viewing?.ThumbPicture(posts.first().id) }
                        CardMediaPanel(place)
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.photo(): Rect = onNodeWithTag(CARD_MEDIA_PHOTO).fetchSemanticsNode().boundsInRoot

    @Test
    fun onePhotoOpensWhereThePillStoodAndAClickClosesIt() = runComposeUiTest {
        open(wide)
        assertEquals(Rect(0f, PILL.toFloat(), WIDTH.toFloat(), PILL + 200f), photo())

        onNodeWithTag(CARD_MEDIA_PHOTO).performClick()
        waitForIdle()

        onNodeWithTag(CARD_MEDIA_PHOTO).assertDoesNotExist()
        assertNull(place.viewer)
    }

    @Test
    fun aClosingPhotoFliesBackIntoItsPill() = runComposeUiTest {
        open(wide)
        mainClock.autoAdvance = false
        checkNotNull(place.viewer).showFullScreen(false)
        val flown = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            onNodeWithTag(SCREEN).captureToImage()
            checkNotNull(screen).drawnFlight
        }.filterNotNull()
        assertTrue(flown.size > 5, "the flight drew ${flown.size} frames")
        assertTrue(flown.zipWithNext().all { (before, after) -> after.width <= before.width + 1f }, "$flown")
        assertTrue(flown.first().width > WIDTH / 2, "$flown")
        assertTrue(flown.last().width < PILL * 2 && flown.last().top < PILL, "$flown")
    }

    @Test
    fun aTallPhotoIsCroppedToTheSpaceTheListLeaves() = runComposeUiTest {
        place.lift = ListLift(lift = 0f, photoLimit = 300f)
        open(tall)
        assertEquals(300f, photo().height)
    }

    @Test
    fun aFarFlipTurnsTheHeightStraightIntoThatOfThePostAskedFor() = runComposeUiTest {
        open(square, tall, tall.copy(id = "taller"), wide)
        assertEquals(PILL + ROW_AND_GAP.toFloat(), photo().top)
        assertEquals(WIDTH.toFloat(), photo().height)

        mainClock.autoAdvance = false
        checkNotNull(place.viewer).pick(3)
        val heights = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            photo().height
        }
        mainClock.autoAdvance = true
        waitForIdle()

        assertTrue(heights.all { it <= WIDTH }, "a post in between showed its height: $heights")
        assertTrue(heights.any { it in 220f..380f }, "the height cut to the next post: $heights")
        assertEquals(200f, photo().height)
    }
}
