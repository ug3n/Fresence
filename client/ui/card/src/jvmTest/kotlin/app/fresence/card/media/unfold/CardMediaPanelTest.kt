package app.fresence.card.media.unfold

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.NOT_DOWNLOADED_TAG
import app.fresence.card.media.Registers
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VIEWER_NOTIFY
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.card.media.VIEWER_SHARE_ANSWER
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.OwnPostActions
import app.fresence.card.tile.POST_RING_AGE
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.ShareReply
import app.fresence.card.tile.TileSeries
import app.fresence.uikit.Answer
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Clip
import fresence.content.v1.Photo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val WIDTH = 400
private const val PILL = 28
private const val ROW_AND_GAP = 68
private const val FRAME = 16L
private const val SLIDE_FRAMES = 40
private const val SCREEN = "screen"
private const val DWELL_PASSED = 100L
private const val ARROW_ZONE = 36f
private const val FIRST_PLACE = 44f
private const val NEIGHBOUR_LEFT = 600
private const val NEIGHBOUR = "neighbour"

@OptIn(ExperimentalTestApi::class)
class CardMediaPanelTest {
    private val square = shot("square", 400, 400)
    private val tall = shot("tall", 400, 800)
    private val wide = shot("wide", 400, 200)
    private val place = CardMediaPlace()
    private var asked by mutableStateOf(true)
    private var viewing: MediaViewing? = null
    private var screen: MediaScreen? = null
    private var panelComposed by mutableStateOf(true)
    private var neighbourClicks = 0
    private val back = Back()

    private class Back : NavigationEventInput() {
        fun press() = dispatchOnBackCompleted()
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.clickAt(at: Offset) {
        onNodeWithTag(SCREEN).performMouseInput { click(at) }
        waitForIdle()
    }

    private fun ComposeUiTest.assertClosed() {
        onNodeWithTag(CARD_MEDIA_PHOTO).assertDoesNotExist()
        assertNull(place.viewer)
    }

    @Test
    fun arrowKeysFlipAndEscClosesAfterAThumbnailClick() = runComposeUiTest {
        open(square, tall, wide)
        thumb("tall").performClick()
        waitForIdle()

        press(Key.Spacebar)
        press(Key.DirectionRight)
        assertEquals(2, shown)
        press(Key.Escape)

        assertClosed()
    }

    @Test
    fun aThumbnailLeavesItsFaceInThePillAndReturnsToIt() = runComposeUiTest {
        asked = false
        open(square, wide)
        mainClock.autoAdvance = false
        fun thumbWidth() = thumb("square").fetchSemanticsNode().boundsInRoot.width
        fun widths() = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            onAllNodesWithTag(cardMediaThumbTag("square")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.width
        }.filterNotNull()

        asked = true
        val out = widths()
        val rest = thumbWidth()
        checkNotNull(place.viewer).showFullScreen(false)
        val home = widths()

        assertTrue(out.min() < rest / 2, "$out to $rest")
        assertTrue(home.last() < rest / 2, "$home from $rest")
    }

    @Test
    fun backClosesTheViewer() = runComposeUiTest {
        open(wide)

        back.press()
        waitForIdle()

        assertClosed()
    }

    @Test
    fun aClickInsideTheCardOrOnAnotherControlDoesNotCloseTheViewer() = runComposeUiTest {
        open(square, wide)

        clickAt(Offset(WIDTH / 2f, PILL / 2f))
        clickAt(Offset(NEIGHBOUR_LEFT + PILL / 2f, PILL / 2f))

        assertEquals(1, neighbourClicks)
        onNodeWithTag(CARD_MEDIA_PHOTO).assertExists()
    }

    @Test
    fun aClickOnEmptySpaceOutsideTheCardClosesTheViewer() = runComposeUiTest {
        open(wide)

        clickAt(Offset(900f, 700f))

        assertClosed()
    }

    @Test
    fun aPanelLeavingTheCardClosesTheViewer() = runComposeUiTest {
        open(wide)

        panelComposed = false
        waitForIdle()

        assertNull(place.viewer)
    }

    private fun shot(id: String, width: Int, height: Int) = SeriesItem.Shot(id, Photo(width = width, height = height), "$id.jpg")

    private fun ComposeUiTest.open(vararg posts: SeriesItem, own: OwnPostActions? = null, share: (SeriesItem) -> Unit = {}) {
        val series = TileSeries(posts.toList(), emptySet(), onShare = share, ownActions = own, place = place)
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(Instant.fromEpochSeconds(0))) {
                MaterialTheme {
                    MediaScreenLayout(Modifier.size(1000.dp, 1200.dp).testTag(SCREEN)) {
                        screen = LocalMediaScreen.current
                        viewing = if (asked) rememberMediaViewing(series, 0, DpSize(PILL.dp, PILL.dp), onDismiss = { asked = false }) else null
                        viewing?.Registers()
                        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                        DisposableEffect(dispatcher) {
                            dispatcher.addInput(back)
                            onDispose { dispatcher.removeInput(back) }
                        }
                        Column(Modifier.width(WIDTH.dp).holdsCardMedia(place)) {
                            Box(Modifier.size(PILL.dp).cardMediaFace(viewing, posts.first().id)) { viewing?.ThumbPicture(posts.first().id) }
                            if (panelComposed) CardMediaPanel(place)
                        }
                        Box(Modifier.offset(x = NEIGHBOUR_LEFT.dp).size(PILL.dp).testTag(NEIGHBOUR).clickable { neighbourClicks++ })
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

    private fun many() = Array(8) { shot("post$it", 400, 400) }

    private fun ComposeUiTest.thumb(id: String) = onNodeWithTag(cardMediaThumbTag(id))

    private fun ComposeUiTest.centre(id: String): Offset = thumb(id).fetchSemanticsNode().boundsInRoot.center

    private fun ComposeUiTest.mouseTo(at: Offset) {
        onNodeWithTag(SCREEN).performMouseInput { moveTo(at) }
        mainClock.advanceTimeBy(DWELL_PASSED)
        waitForIdle()
    }

    private val shown: Int get() = checkNotNull(place.viewer).heading

    @Test
    fun aClickOnAThumbnailShowsItsPostAndOnePostHasNoThumbnails() = runComposeUiTest {
        open(square, wide)
        thumb("square").assertIsSelected()

        thumb("wide").performClick()
        waitForIdle()

        thumb("wide").assertIsSelected()
        assertEquals(200f, photo().height)
    }

    @Test
    fun aMouseGoingDownFlipsNothingAndGoingSidewaysFlipsToTheThumbnailUnderIt() = runComposeUiTest {
        open(square, tall, wide)
        val start = centre("square")
        mouseTo(start)
        mouseTo(start + Offset(2f, 25f))
        mouseTo(start + Offset(-2f, 200f))
        assertEquals(0, shown)

        mouseTo(centre("wide"))

        assertEquals(2, shown)
    }

    @Test
    fun aWheelNotchFlipsOnePostAndTheRowKeepsItInViewWithItsNeighbour() = runComposeUiTest {
        open(*many())
        val rowStart = centre("post0").x
        repeat(5) {
            onNodeWithTag(CARD_MEDIA_PHOTO).performMouseInput {
                moveTo(center)
                scroll(1f)
            }
            waitForIdle()
        }

        assertEquals(5, shown)
        assertTrue(centre("post0").x < rowStart)
        assertEquals(72f, thumb("post6").fetchSemanticsNode().boundsInRoot.width)
    }

    @Test
    fun aFlipFromOutsideTheRowScrollsItToThePost() = runComposeUiTest {
        open(*many())

        checkNotNull(place.viewer).flipTo(7)
        waitForIdle()

        assertEquals(72f, thumb("post7").fetchSemanticsNode().boundsInRoot.width)
    }

    @Test
    fun anArrowShiftsTheRowWithoutFlippingAndHoverDoesNotScrollIt() = runComposeUiTest {
        open(*many())
        onNodeWithTag(CARD_MEDIA_BACK).assertDoesNotExist()
        val rest = centre("post3").x

        onNodeWithTag(CARD_MEDIA_AHEAD).performClick()
        waitForIdle()
        assertEquals(0, shown)
        assertTrue(centre("post3").x < rest)
        onNodeWithTag(CARD_MEDIA_BACK).assertExists()

        val shifted = centre("post3").x
        mouseTo(centre("post3"))
        mouseTo(centre("post5"))
        assertEquals(5, shown)
        assertEquals(shifted, centre("post3").x)
    }

    private fun ComposeUiTest.assertWholeBetweenTheArrows(vararg ids: String) = ids.forEach {
        val cell = thumb(it).fetchSemanticsNode().boundsInRoot
        assertTrue(cell.width == 72f && cell.left >= ARROW_ZONE && cell.right <= WIDTH - ARROW_ZONE, "$it at $cell")
    }

    @Test
    fun aClickOnAThumbnailHalfUnderAnArrowBringsItInViewWithItsNeighbour() = runComposeUiTest {
        open(*many())

        clickAt(Offset(thumb("post4").fetchSemanticsNode().boundsInRoot.left + 8f, centre("post0").y))

        assertEquals(4, shown)
        assertWholeBetweenTheArrows("post4", "post5")
    }

    @Test
    fun anArrowButtonBringsTheThirdThumbnailOnToTheFirstPlace() = runComposeUiTest {
        open(*many())
        fun left(id: String) = thumb(id).fetchSemanticsNode().boundsInRoot.left

        onNodeWithTag(CARD_MEDIA_AHEAD).performClick()
        waitForIdle()

        assertEquals(FIRST_PLACE, left("post3"))
    }

    @Test
    fun arrowKeysKeepTheCurrentPostBetweenTwoNeighboursMidRow() = runComposeUiTest {
        open(*many())
        repeat(5) { press(Key.DirectionRight) }
        assertEquals(5, shown)
        assertWholeBetweenTheArrows("post4", "post5", "post6")

        val stood = centre("post5").x
        press(Key.DirectionLeft)

        assertEquals(4, shown)
        assertEquals(stood, centre("post5").x)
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

    private fun ComposeUiTest.clickByMouse(tag: String) {
        onNodeWithTag(tag).performMouseInput {
            moveTo(center)
            click()
        }
        waitForIdle()
    }

    @Test
    fun theCrossShowsOnlyUnderTheMouseAndClosesThePhoto() = runComposeUiTest {
        open(wide)
        onNodeWithTag(VIEWER_CLOSE).assertDoesNotExist()

        mouseTo(photo().center)
        onNodeWithTag(VIEWER_CLOSE).assertExists()

        mouseTo(Offset(900f, 1100f))
        onNodeWithTag(VIEWER_CLOSE).assertDoesNotExist()

        mouseTo(photo().center)
        clickByMouse(VIEWER_CLOSE)

        onNodeWithTag(CARD_MEDIA_PHOTO).assertDoesNotExist()
        assertNull(place.viewer)
    }

    @Test
    fun shareIsAlwaysOnThePhotoBottomRightAndAnswersWithoutClosingIt() = runComposeUiTest {
        val answer = Answer<ShareReply> { 1.seconds }
        val shared = mutableListOf<String>()
        open(
            wide,
            share = ShareAction(answer) {
                shared += it.id
                answer.show(ShareReply.COPIED)
            },
        )
        val share = onNodeWithTag(VIEWER_SHARE).fetchSemanticsNode().boundsInRoot
        assertEquals(photo().bottomRight - Offset(16f, 16f), share.bottomRight)

        clickByMouse(VIEWER_SHARE)

        assertEquals(listOf("wide"), shared)
        onNodeWithTag(VIEWER_SHARE_ANSWER).assertExists()
        onNodeWithTag(CARD_MEDIA_PHOTO).assertExists()
    }

    @Test
    fun aFriendsPostHasNoDeleteAndNoNotify() = runComposeUiTest {
        open(wide)
        mouseTo(photo().center)

        onNodeWithTag(VIEWER_DELETE).assertDoesNotExist()
        onNodeWithTag(VIEWER_NOTIFY).assertDoesNotExist()
    }

    @Test
    fun anOwnPostIsNotifiedAndDeletedOnlyAfterAskingFromThePhoto() = runComposeUiTest {
        val done = mutableListOf<String>()
        open(wide, own = OwnPostActions({ false }, { done += "notify ${it.id}" }, { done += "delete ${it.id}" }))

        clickByMouse(VIEWER_NOTIFY)
        clickByMouse(VIEWER_DELETE)
        assertEquals(listOf("notify wide"), done)
        clickByMouse(VIEWER_DELETE)

        assertEquals(listOf("notify wide", "delete wide"), done)
        onNodeWithTag(CARD_MEDIA_PHOTO).assertExists()
    }

    @Test
    fun aPostThatIsNotDownloadedSaysSoAndCannotBeShared() = runComposeUiTest {
        open(wide.copy(file = null))

        onNodeWithTag(NOT_DOWNLOADED_TAG).assertExists()
        onNodeWithTag(VIEWER_SHARE).assertIsNotEnabled()
    }

    @Test
    fun aClipHasItsMeterBetweenTheAgeAndShare() = runComposeUiTest {
        open(SeriesItem.Reel(ClipPost("clip", Clip(posted_at = java.time.Instant.EPOCH)), "clip.mp4"))
        val age = onNodeWithTag(POST_RING_AGE).fetchSemanticsNode().boundsInRoot
        val meter = onNodeWithTag(VIEWER_METER).fetchSemanticsNode().boundsInRoot
        val share = onNodeWithTag(VIEWER_SHARE).fetchSemanticsNode().boundsInRoot

        assertTrue(age.right < meter.left && meter.right < share.left, "$age $meter $share")
    }
}
