@file:Suppress("ktlint:compose:mutable-state-autoboxing")

package app.fresence.card.tile

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.LastClipLinger
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.SeriesPager
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_HEADER
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VIEWER_PANEL
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.editor.moved
import app.fresence.ui.room.NoMotion
import app.fresence.uikit.FrameCount
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.captureToImage
import app.fresence.uikit.position
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import fresence.content.v1.OnMissing
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import androidx.compose.runtime.State as ComposeState

@OptIn(ExperimentalTestApi::class)
class SeriesPlayerTest {
    private var mediaScreen: MediaScreen? = null
    private val start = Instant.parse("2026-10-01T12:00:00Z")

    @Suppress("ktlint:standard:max-line-length")
    private fun ComposeUiTest.openSeries(
        items: List<SeriesItem>,
        shown: MutableList<String>,
        open: Boolean = true,
        onCardClick: () -> Unit = {},
        widgets: ComposeState<List<Widget>> = mutableStateOf(MediaTiles),
        fontScale: ComposeState<Float> = mutableStateOf(1f),
        cards: CardAmbient = CardAmbient(),
        host: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ): MutableState<List<SeriesItem>> {
        val posted = mutableStateOf(items)
        mainClock.autoAdvance = false
        setContent {
            val live = posted.value
            val photos = live.filterIsInstance<SeriesItem.Shot>()
            val clips = live.filterIsInstance<SeriesItem.Reel>()
            val state = elements {
                photos.lastOrNull()?.let { photo(it.photo) }
                clips.lastOrNull()?.let { clip(it.clip) }
            }
            val series = remember(live) { TileSeries(live, emptySet(), onShare = {}) { shown += it.id } }
            val density = LocalDensity.current
            TileTime(start, *LocalCardAmbient providesWithMedia cards, LocalDensity provides Density(density.density, fontScale.value)) {
                MaterialTheme {
                    WithFullScreen(on = true) {
                        host {
                            mediaScreen = LocalMediaScreen.current
                            Box(Modifier.clickable(onClick = onCardClick)) {
                                CardGrid(widgets.value.views(state), GridKind.DETAIL, photos.lastOrNull()?.file, clips.lastOrNull()?.file, series = series)
                            }
                        }
                    }
                }
            }
        }
        advance(CARD_RESIZE_MS.milliseconds * 2)
        if (open) openTile(listOf(PHOTO_TILE, CLIP_TILE).first { onAllNodesWithContentDescription(it).fetchSemanticsNodes().isNotEmpty() })
        return posted
    }

    private fun ComposeUiTest.openTile(label: String, index: Int = 0) {
        onAllNodesWithContentDescription(label)[index].performTouchInput { click(center) }
        advance(CARD_RESIZE_MS.milliseconds * 4)
    }

    private fun runPixelPhoneUiTest(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(PhoneWindow) { block() }

    private fun runPhoneUiTest(block: ComposeUiTest.() -> Unit) = runPixelPhoneUiTest { block() }

    private fun ComposeUiTest.advance(by: Duration) {
        mainClock.advanceTimeBy(by.inWholeMilliseconds)
        waitForIdle()
    }

    private fun ComposeUiTest.advanceUntil(shows: () -> Boolean) = waitUntil(timeoutMillis = UI_WAIT_MS) {
        advance(FRAME)
        shows()
    }

    private fun ComposeUiTest.advanceUntilTheReplayGlyphShows() =
        advanceUntil { onAllNodesWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.tap(at: Offset = Offset(0.5f, 0.3f)) {
        onRoot().performTouchInput { click(Offset(width * at.x, height * at.y)) }
        advance(FRAME)
    }

    private fun ComposeUiTest.dragAcross(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        onRoot().performTouchInput {
            down(Offset(fromX, fromY))
            moveTo(Offset(toX, toY))
        }
        advance(FRAME * 3)
        onRoot().performTouchInput { up() }
        advance(FRAME * 3)
    }

    private fun ComposeUiTest.stage() = onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions), useUnmergedTree = true)

    private fun ComposeUiTest.press(key: Key) {
        stage().performKeyInput { pressKey(key) }
        advance(CARD_RESIZE_MS.milliseconds * 2)
    }

    private fun ComposeUiTest.scroll(delta: Float, wheel: ScrollWheel) {
        stage().performMouseInput {
            moveTo(center)
            scroll(delta, wheel)
        }
        advance(FRAME)
    }

    private fun ComposeUiTest.swipe(forward: Boolean) {
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * if (forward) 0.8f else 0.2f, y), Offset(width * if (forward) 0.2f else 0.8f, y), durationMillis = 200)
        }
        advance(CARD_RESIZE_MS.milliseconds * 2)
    }

    @Test
    fun aPlayingClipLandingBackInItsTileDoesNotWaitTheStartDwell() = runPhoneUiTest {
        val playing = CopyOnWriteArrayList<String?>()
        val marks = FrameMarks { key, value -> if (key == FrameCount.ANIMATED_TILES.key) playing += value }
        openSeries(listOf(reel("a", 1, start)), mutableListOf(), open = false, cards = CardAmbient(FakeClipDecoder())) {
            CompositionLocalProvider(LocalFrameMarks provides marks) { it() }
        }
        advance(1.seconds)
        val beforeOpen = playing.lastOrNull()
        assertTrue(beforeOpen != null && beforeOpen != "0", "the clip tile did not play before the viewer opened: $playing")
        openTile(listOf(PHOTO_TILE, CLIP_TILE).first { onAllNodesWithContentDescription(it).fetchSemanticsNodes().isNotEmpty() })
        onNodeWithContentDescription(CLOSE).performClick()
        var frames = 0
        while (mediaScreen?.opened?.isEmpty() != true && frames++ < LANDING_FRAMES) advance(FRAME)
        advance(FRAME * 2)
        assertEquals(beforeOpen, playing.lastOrNull(), "the clip landed in its tile and stood on its still for the start dwell: $playing")
    }

    @Test
    fun aPhotoInASeriesStaysUntilSwiped() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        advance(12.seconds)
        assertEquals(listOf("a"), shown)
        swipe(forward = true)
        assertEquals(listOf("a", "b"), shown)
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    private fun ComposeUiTest.dragThatIsCancelled(from: Offset, by: Offset) {
        onRoot().performTouchInput { down(Offset(width * from.x, height * from.y)) }
        repeat(CANCELLED_DRAG_MOVES) {
            onRoot().performTouchInput { moveBy(Offset(width * by.x, height * by.y) / CANCELLED_DRAG_MOVES.toFloat(), delayMillis = 32) }
            advance(FRAME * 2)
        }
        cancelTouch(onRoot())
        advance(CARD_RESIZE_MS.milliseconds * 4)
    }

    @Test
    fun aFarPullThatEndsInACancelBringsTheViewerBackInsteadOfClosingIt() = runPhoneUiTest {
        openSeries(listOf(shot("a", 1, start)), mutableListOf())
        dragThatIsCancelled(from = Offset(0.5f, 0.3f), by = Offset(0f, 0.5f))
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    @Test
    fun aFarPageSwipeThatEndsInACancelReturnsToItsPageInsteadOfTurningIt() = runPhoneUiTest {
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), mutableListOf())
        dragThatIsCancelled(from = Offset(0.9f, 0.3f), by = Offset(-0.8f, 0f))
        onNodeWithTag(VIEWER_DOTS).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 / 3"))
    }

    @Test
    fun tappingEitherHalfOfAPhotoDoesNotStepOrCloseTheViewer() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        tap(Offset(0.85f, 0.5f))
        tap(Offset(0.15f, 0.5f))
        advance(6.seconds)
        assertEquals(listOf("a"), shown)
        onNodeWithContentDescription(CLOSE).assertExists()
        swipe(forward = true)
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    fun rightAndLeftArrowsStepThroughTheSeries() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionLeft)
        assertEquals(listOf("a", "b", "c", "b"), shown)
    }

    @Test
    fun theArrowKeysStillStepAfterTheSoundToggleWasClickedWithAMouse() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        val decoder = FakeClipDecoder(soundIn = { true }, playhead = 5.seconds, length = 10.seconds, mutedShows = true)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), shown, cards = CardAmbient(decoder))
        press(Key.PageDown)
        onNode(isToggleable()).performMouseInput { click() }
        advance(CARD_RESIZE_MS.milliseconds * 2)
        press(Key.DirectionLeft)
        assertEquals(listOf("a", "b", "a"), shown)
    }

    @Test
    fun oneHorizontalTouchpadSwipeStepsOneItem() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        repeat(6) { scroll(0.5f, ScrollWheel.Horizontal) }
        advance(CARD_RESIZE_MS.milliseconds * 2)
        assertEquals(listOf("a", "b"), shown)
        scroll(-1f, ScrollWheel.Horizontal)
        advance(CARD_RESIZE_MS.milliseconds * 2)
        assertEquals(listOf("a", "b", "a"), shown)
    }

    @Test
    fun theVerticalWheelStepsOneItemPerGesture() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        repeat(3) { scroll(0.5f, ScrollWheel.Vertical) }
        advance(CARD_RESIZE_MS.milliseconds * 2)
        assertEquals(listOf("a", "b"), shown)
        scroll(-1f, ScrollWheel.Vertical)
        advance(CARD_RESIZE_MS.milliseconds * 2)
        assertEquals(listOf("a", "b", "a"), shown)
    }

    @Test
    fun aMouseOverTheFrameShowsNoStepButtons() = runPhoneUiTest {
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), mutableListOf())
        stage().performMouseInput { moveTo(center) }
        advance(1.seconds)
        onNodeWithContentDescription(NEXT).assertDoesNotExist()
        onNodeWithContentDescription(PREVIOUS).assertDoesNotExist()
    }

    @Test
    fun aTouchShowsNoStepButtons() = runPhoneUiTest {
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), mutableListOf())
        swipe(forward = true)
        onNodeWithContentDescription(NEXT).assertDoesNotExist()
        onNodeWithContentDescription(PREVIOUS).assertDoesNotExist()
    }

    @Test
    fun aSwipeHeldPastHalfwayKeepsTheItemUntilItIsReleased() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        onRoot().performTouchInput {
            val y = height * 0.3f
            down(Offset(width * 0.8f, y))
            repeat(10) { moveBy(Offset(-width * 0.05f, 0f)) }
        }
        advance(1.seconds)
        assertEquals(listOf("a"), shown)
        onRoot().performTouchInput { up() }
        advance(1.seconds)
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    fun aSeriesPagerFirstLaidOutAtZeroSizeKeepsItsPage() = runPhoneUiTest {
        val items = listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start))
        val pager = PagerState(0) { items.size }
        val side = mutableStateOf(0.dp)
        setContent {
            Box(Modifier.size(side.value)) { SeriesPager(TileOpening(null, items = items) {}, pager, cropped = true, shownId = { "a" }) }
        }
        waitForIdle()
        side.value = 200.dp
        waitForIdle()
        assertEquals(0, pager.currentPage)
    }

    private fun ComposeUiTest.pause() = press(Key.Spacebar)

    private fun ComposeUiTest.clipFrame(): IntRect = checkNotNull(liveBounds()) { "the clip shows no picture" }

    private fun ComposeUiTest.squareClipUnderItsControls(): IntRect = clipFrame().let { it.copy(bottom = it.top + it.width) }

    private fun ComposeUiTest.meter(): Rect = onNodeWithTag(VIEWER_METER, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.let {
        val edge = with(density) { 24.dp.toPx() }
        it.copy(left = it.left + edge, right = it.right - edge)
    }

    private fun seekDecoder(playhead: Duration) = FakeClipDecoder(playhead = playhead, length = 10.seconds, frame = { solid(Color.Green) }, showsSeeks = true)

    @Test
    fun aSeekTapHoldsTheSeekedFrameWithTheScaleAtZero() = runSkikoComposeUiTest(PhoneWindow, effectContext = NoMotion) {
        val decoder = seekDecoder(2.seconds)
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        advance(3.seconds)
        pause()
        val paused = decoder.pauses.getValue("a.mp4")
        assertEquals(2.seconds, paused.value)
        val meter = meter()
        onRoot().performTouchInput { click(meter.center) }
        val held = List(SEEK_HOLD_FRAMES) {
            advance(FRAME)
            paused.value
        }
        val at = held.last()
        assertTrue(at != null && at > 4.seconds && at < 6.seconds, "paused at $at")
        assertTrue(held.all { it == at }, "the held frame moved after the seek tap: $held")
    }

    @Test
    fun aSeriesEndingOnAStepShowsTheReplayGlyphOnTheOpenClip() = runPhoneUiTest {
        val end = CompletableDeferred<Unit>()
        val decoder = FakeClipDecoder(endsOn = end, playhead = 5.seconds, length = 10.seconds)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        advance(1.seconds)
        end.complete(Unit)
        advanceUntilTheReplayGlyphShows()

        stage().assert(SemanticsMatcher("offers play") { it.config[SemanticsActions.OnClick].label == "Play" })
        onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).assertExists()
        assertEquals(1, decoder.starts.size)
    }

    @Test
    fun theReplayGlyphSitsInTheMiddleOfTheClipNotOfTheScreen() = runPixelPhoneUiTest {
        val end = CompletableDeferred<Unit>()
        val decoder = FakeClipDecoder(endsOn = end, playhead = 5.seconds, length = 10.seconds, frame = { solid(Color.Green) }, mutedShows = true)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        advance(1.seconds)
        val clip = squareClipUnderItsControls()
        end.complete(Unit)
        advanceUntilTheReplayGlyphShows()

        val glyph = onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        assertTrue(abs(glyph.x - clip.center.x) <= 2f && abs(glyph.y - clip.center.y) <= 2f, "the glyph at $glyph is off the clip $clip")
    }

    private fun ComposeUiTest.openEndedClipAfterAPhoto(): IntRect {
        val end = CompletableDeferred<Unit>()
        val decoder = FakeClipDecoder(endsOn = end, playhead = 5.seconds, length = 10.seconds, frame = { solid(Color.Green) }, mutedShows = true)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        advance(1.seconds)
        val clip = clipFrame()
        end.complete(Unit)
        advanceUntilTheReplayGlyphShows()
        advance(2.seconds)
        return clip
    }

    private fun ComposeUiTest.holdSwipeBack(travel: Float) {
        onRoot().performTouchInput {
            down(Offset(width * 0.1f, height * 0.3f))
            repeat(STEPS) { moveBy(Offset(width * travel / STEPS, 0f)) }
        }
        advance(CARD_RESIZE_MS.milliseconds)
    }

    private fun ComposeUiTest.filmTakesTouches(): Boolean =
        onAllNodesWithTag(VIEWER_METER, useUnmergedTree = true).fetchSemanticsNodes().any { it.layoutInfo.isPlaced }

    @Test
    fun anEndedClipsReplayGlyphLeavesWithItsPageInsteadOfStayingOverThePhoto() = runPixelPhoneUiTest {
        val clip = openEndedClipAfterAPhoto()
        holdSwipeBack(0.6f)
        val node = onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val glyph = node.positionInRoot + Offset(node.size.width / 2f, node.size.height / 2f)
        assertTrue(glyph.x - clip.center.x > clip.width / 3f, "the glyph stayed at $glyph while the clip $clip slid away")
    }

    @Test
    fun theFilmStopsTakingTouchesAsItsPageLeaves() = runPhoneUiTest {
        openEndedClipAfterAPhoto()
        assertTrue(filmTakesTouches())
        holdSwipeBack(0.6f)
        assertFalse(filmTakesTouches(), "the film still seeks while its clip slides away")
    }

    @Test
    fun aClipSlidingOutIsCutAtItsPagesEdgeInsteadOfBleedingIntoThePageComingIn() = runPixelPhoneUiTest {
        openEndedClipAfterAPhoto()
        holdSwipeBack(0.6f)
        val image = onRoot().captureToImage().toPixelMap()
        val pageEdge = (image.width * (0.6f - SLIDE_TOLERANCE)).toInt()
        val bleed = (0 until pageEdge).sumOf { x -> (0 until image.height step 4).count { y -> isLive(image[x, y]) } }
        assertEquals(0, bleed, "the sliding clip shows left of its page, over the page coming in")
    }

    @Test
    fun aPausedClipComesBackOnTheFrameItWasLeftOnInsteadOfJumpingFromItsFirstFrame() = runPixelPhoneUiTest {
        val decoder = FakeClipDecoder(
            playhead = 5.seconds,
            length = 10.seconds,
            still = { solid(Color.Green) },
            frame = { solid(Color.Red) },
            mutedShows = true,
        )
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        advance(1.seconds)
        pause()
        advance(1.seconds)
        val clip = checkNotNull(liveBounds(::isLeftFrame)) { "the paused clip shows no frame" }
        press(Key.PageUp)
        advance(1.seconds)
        onRoot().performKeyInput { pressKey(Key.PageDown) }
        val shown = (0 until LANDING_FRAMES).map {
            advance(FRAME)
            onRoot().captureToImage().toPixelMap()[clip.left + clip.width / 4, clip.top + clip.height / 4]
        }
        val firstFrame = shown.indices.filter { isLive(shown[it]) }
        assertTrue(firstFrame.isEmpty(), "the clip showed its first frame on frames $firstFrame before the frame it was left on")
        assertTrue(isLeftFrame(shown.last()), "the clip came back showing ${shown.last()}")
    }

    @Test
    fun aPausedClipSeeksWhenTheMeterIsDraggedAndStaysPausedOnRelease() = runPhoneUiTest {
        val decoder = seekDecoder(5.seconds)
        val cards = CardAmbient(decoder)
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = cards)
        advance(3.seconds)
        pause()
        advance(FRAME)
        val paused = decoder.pauses.getValue("a.mp4")
        assertEquals(5.seconds, paused.value)
        val meter = meter()
        dragAcross(meter.center.x, meter.center.y, meter.left + meter.width * 0.75f, meter.center.y)
        advance(1.seconds)
        val at = paused.value
        assertTrue(at != null && at > 6.seconds && at < 8.seconds, "paused at $at")
    }

    @Test
    fun aTapOnAPlayingClipsMeterMovesItsPlayerThereAndPlaysOn() = runPhoneUiTest {
        val decoder = seekDecoder(2.seconds)
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        assertATapOnTheMeterSeeksAndPlaysOn(decoder)
    }

    @Test
    fun aTapOnAPlayingClipsMeterInTheTilelessViewerMovesItsPlayerThereAndPlaysOn() = runPhoneUiTest {
        val decoder = seekDecoder(2.seconds)
        openTileless(listOf(reel("a", 2, start), shot("b", 1, start)), CardAmbient(decoder))
        assertATapOnTheMeterSeeksAndPlaysOn(decoder)
    }

    @Test
    fun aShortClipAfterALongerOneShowsItsOwnLength() = runPhoneUiTest {
        val decoder = FakeClipDecoder(
            mutedShows = true,
            playing = { file, _, show ->
                if (file == "a.mp4") {
                    show(ImageBitmap(1, 1), 7.seconds, 8.seconds)
                    delay(500)
                } else {
                    show(ImageBitmap(1, 1), Duration.ZERO, 3.seconds)
                    awaitCancellation()
                }
            },
        )
        val shown = mutableListOf<String>()
        openTileless(listOf(reel("a", 2, start), reel("b", 1, start)), CardAmbient(decoder), shown)
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            advance(FRAME)
            shown.size == 2
        }
        advance(1.seconds)
        onNodeWithText("0:00 / 0:03").assertExists()
        onNodeWithText("0:08", substring = true).assertDoesNotExist()
    }

    @Test
    fun aClipThatEndedPlaysAgainWhenSteppedBackToInsteadOfShowingTheReplayGlyph() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        val shown = mutableListOf<String>()
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), shown, cards = CardAmbient(decoder))
        assertAnEndedClipPlaysAgainWhenSteppedBackTo(decoder) { shown.size == 2 }
    }

    @Test
    fun aClipThatEndedInTheTilelessViewerPlaysAgainWhenSteppedBackToInsteadOfShowingTheReplayGlyph() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        val shown = mutableListOf<String>()
        openTileless(listOf(reel("a", 2, start), shot("b", 1, start)), CardAmbient(decoder), shown)
        assertAnEndedClipPlaysAgainWhenSteppedBackTo(decoder) { shown.size == 2 }
    }

    @Test
    fun aLastClipThatEndedInTheTilelessViewerPlaysAgainWhenLeftAndSteppedBackTo() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        openTileless(listOf(shot("a", 2, start), reel("b", 1, start)), CardAmbient(decoder))
        press(Key.PageDown)
        advanceUntilTheReplayGlyphShows()
        press(Key.PageUp)
        val starts = decoder.starts.size
        press(Key.PageDown)
        advance(1.seconds)

        onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).assertDoesNotExist()
        assertTrue(decoder.starts.size > starts, "the clip did not start again")
        assertNull(decoder.starts.last(), "the clip did not start from its beginning: ${decoder.starts}")
        assertNull(decoder.pauses.getValue("b.mp4").value, "the clip stepped back to is held instead of playing")
    }

    @Test
    fun aClipPagedOntoInTheTilelessViewerStartsOnce() = runPhoneUiTest {
        val decoder = FakeClipDecoder(playhead = 5.seconds, length = 10.seconds)
        openTileless(listOf(shot("a", 2, start), reel("b", 1, start)), CardAmbient(decoder))
        press(Key.PageDown)
        advance(1.seconds)

        assertEquals(listOf<Duration?>(null), decoder.starts.toList(), "the clip paged onto started more than once")
    }

    @Test
    fun aLastClipThatEndedPlaysAgainWhenDraggedOntoTheItemBeforeAndBackWithoutSettling() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        assertAnEndedLastClipPlaysAgainWhenDraggedAwayAndBack(decoder)
    }

    @Test
    fun aLastClipThatEndedInTheTilelessViewerPlaysAgainWhenDraggedOntoTheItemBeforeAndBackWithoutSettling() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        openTileless(listOf(shot("a", 2, start), reel("b", 1, start)), CardAmbient(decoder))
        assertAnEndedLastClipPlaysAgainWhenDraggedAwayAndBack(decoder)
    }

    private fun ComposeUiTest.assertAnEndedLastClipPlaysAgainWhenDraggedAwayAndBack(decoder: FakeClipDecoder) {
        press(Key.PageDown)
        advanceUntilTheReplayGlyphShows()
        val starts = decoder.starts.size
        onRoot().performTouchInput {
            down(Offset(width * 0.1f, height * 0.3f))
            repeat(15) { moveBy(Offset(width * 0.05f, 0f)) }
        }
        advance(FRAME * 3)
        onRoot().performTouchInput {
            repeat(15) { moveBy(Offset(-width * 0.05f, 0f)) }
            up()
        }
        advance(1.seconds)

        onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).assertDoesNotExist()
        assertTrue(decoder.starts.size > starts, "the clip did not start again")
        assertNull(decoder.starts.last(), "the clip did not start from its beginning: ${decoder.starts}")
    }

    private fun ComposeUiTest.assertAnEndedClipPlaysAgainWhenSteppedBackTo(decoder: FakeClipDecoder, ended: () -> Boolean) {
        repeat(50) { if (!ended()) advance(FRAME) }
        assertTrue(ended(), "the clip never ended")
        advance(CARD_RESIZE_MS.milliseconds * 2)
        val starts = decoder.starts.size
        press(Key.PageUp)
        advance(1.seconds)

        onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).assertDoesNotExist()
        assertTrue(decoder.starts.size > starts, "the clip did not start again")
        assertNull(decoder.starts.last(), "the clip did not start from its beginning: ${decoder.starts}")
        assertNull(decoder.pauses.getValue("a.mp4").value, "the clip stepped back to is held instead of playing")
    }

    private fun ComposeUiTest.openTileless(items: List<SeriesItem>, cards: CardAmbient, shown: MutableList<String> = mutableListOf()) {
        mainClock.autoAdvance = false
        setContent {
            val series = remember(items) { TileSeries(items, emptySet()) { shown += it.id } }
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme { WithFullScreen(on = true) { HostedViewer(series, 0, Rect(0f, 0f, 100f, 100f), {}, {}) } }
            }
        }
        advance(CARD_RESIZE_MS.milliseconds * 4)
    }

    private fun ComposeUiTest.assertATapOnTheMeterSeeksAndPlaysOn(decoder: FakeClipDecoder) {
        advance(1.seconds)
        val held = decoder.pauses.getValue("a.mp4")
        assertNull(held.value, "the clip is not playing before the tap")
        val meter = meter()
        onRoot().performTouchInput { click(Offset(meter.left + meter.width * 0.75f, meter.center.y)) }
        val seen = List(SEEK_HOLD_FRAMES) {
            advance(FRAME)
            held.value
        }
        assertTrue(seen.any { it != null && it > 7.seconds && it < 8.seconds }, "the player never went to the tapped point: $seen")
        assertNull(seen.last(), "the clip stayed paused after the tap: $seen")
    }

    @Test
    fun holdingAClipPausesItsPlayerUntilReleased() = runPhoneUiTest {
        val decoder = FakeClipDecoder()
        val cards = CardAmbient(decoder)
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = cards)
        advance(3.seconds)
        assertNull(decoder.pauses.getValue("a.mp4").value)
        onRoot().performTouchInput { down(center) }
        advance(1.seconds)
        assertNotNull(decoder.pauses.getValue("a.mp4").value)
        onRoot().performTouchInput { up() }
        advance(FRAME * 3)
        assertNull(decoder.pauses.getValue("a.mp4").value)
    }

    @Test
    fun holdingTheClipAfterSteppingToItPausesItsPlayer() = runPhoneUiTest {
        val decoder = FakeClipDecoder()
        val cards = CardAmbient(decoder)
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = cards)
        advance(3.seconds)
        swipe(forward = true)
        advance(3.seconds)
        assertNull(decoder.pauses.getValue("b.mp4").value)
        onRoot().performTouchInput { down(center) }
        advance(1.seconds)
        assertNotNull(decoder.pauses.getValue("b.mp4").value)
        onRoot().performTouchInput { up() }
    }

    @Test
    fun theNextClipStartsOnlyOnceTheSlideLands() = runPhoneUiTest {
        val decoder = FakeClipDecoder()
        val cards = CardAmbient(decoder)
        val shown = mutableListOf<String>()
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), shown, cards = cards)
        advance(3.seconds)
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.8f, y), Offset(width * 0.2f, y), durationMillis = 200)
        }
        advance(FRAME * 3)
        assertEquals(listOf("a"), shown)
        assertNull(decoder.pauses["b.mp4"])
        advance(1.seconds)
        assertEquals(listOf("a", "b"), shown)
        assertNull(decoder.pauses.getValue("b.mp4").value)
    }

    @Test
    fun aFlingWhoseLastMoveComesWithTheLiftStillGlides() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        onRoot().performTouchInput {
            val y = height * 0.3f
            down(Offset(width * 0.6f, y))
            repeat(3) { moveBy(Offset(-width * 0.05f, 0f), delayMillis = 8) }
            up()
        }
        mainClock.advanceTimeByFrame()
        assertEquals(listOf("a"), shown)
        advance(1.seconds)
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    fun aShortQuickSwipeStepsToo() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.6f, y), Offset(width * 0.48f, y), durationMillis = 50)
        }
        advance(CARD_RESIZE_MS.milliseconds * 2)
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    fun aSlowSwipePastAFifthOfTheWidthSteps() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        slowSwipe(travel = 0.3f)
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    fun aSlowSwipeShorterThanAFifthOfTheWidthStaysOnTheItem() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        slowSwipe(travel = 0.1f)
        assertEquals(listOf("a"), shown)
    }

    private fun ComposeUiTest.slowSwipe(travel: Float) {
        onRoot().performTouchInput {
            val y = height * 0.3f
            down(Offset(width * 0.7f, y))
            repeat(SLOW_SWIPE_MOVES) { moveBy(Offset(-width * travel / SLOW_SWIPE_MOVES, 0f), delayMillis = 40) }
            moveBy(Offset.Zero, delayMillis = 300)
            up()
        }
        advance(CARD_RESIZE_MS.milliseconds * 2)
    }

    @Test
    fun aSwipePastTheLastItemStaysOnItAndOpen() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        swipe(forward = true)
        swipe(forward = true)
        onNodeWithContentDescription(CLOSE).assertExists()
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    fun aTapOnTheLastPhotoKeepsFullScreenOpen() = runPhoneUiTest {
        openSeries(listOf(shot("a", 1, start)), mutableListOf())
        advance(1.seconds)
        onNodeWithContentDescription(CLOSE).assertExists()
        tap()
        advance(CARD_RESIZE_MS.milliseconds * 2)
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    @Test
    fun swipingLeftStepsForwardAndRightBack() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        swipe(forward = true)
        assertEquals(listOf("a", "b"), shown)
        swipe(forward = false)
        assertEquals(listOf("a", "b", "a"), shown)
    }

    @Test
    fun aSwipeBeforeTheFirstItemStaysOnIt() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), shown)
        swipe(forward = false)
        assertEquals(listOf("a"), shown)
    }

    @Test
    fun aClipPlaysToItsEndThenTheNextItemShows() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1)
        val cards = CardAmbient(decoder)
        val shown = mutableListOf<String>()
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), shown, cards = cards)
        repeat(50) { if (shown.size < 2) advance(FRAME) }
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    fun theTileCollapsesThreeSecondsAfterTheLastClipEnds() = runPhoneUiTest {
        val cards = CardAmbient(FakeClipDecoder(endingPlays = 1))
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), shown, cards = cards)
        press(Key.DirectionRight)
        advance(2.seconds)
        assertEquals(listOf("a", "b"), shown)
        onNodeWithContentDescription(CLOSE).assertExists()
        advance(2.seconds)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
    }

    @Test
    fun aClipThatEndsWhilePausedFinishesOnceResumed() = runPhoneUiTest {
        val end = CompletableDeferred<Unit>()
        val decoder = FakeClipDecoder(endsOn = end)
        val cards = CardAmbient(decoder)
        val shown = mutableListOf<String>()
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), shown, cards = cards)
        advance(1.seconds)
        pause()
        assertNotNull(decoder.pauses.getValue("a.mp4").value)
        end.complete(Unit)
        advance(1.seconds)
        pause()
        advance(4.seconds)
        assertEquals(listOf("a", "b"), shown)
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    @Test
    fun aSeriesWhoseClipsAllFailShowsEachMessageAndStaysOnTheLastStill() = runPhoneUiTest {
        val decoder = FakeClipDecoder(fails = true)
        val cards = CardAmbient(decoder)
        val shown = mutableListOf<String>()
        openSeries(listOf(reel("a", 3, start), reel("b", 2, start), reel("c", 1, start)), shown, cards = cards)
        advance(1.seconds)
        assertEquals(listOf("a"), shown)
        assertEquals(1, decoder.starts.size)
        advance(2.seconds)
        assertEquals(listOf("a", "b"), shown)
        advance(LastClipLinger)
        assertEquals(listOf("a", "b", "c"), shown)
        onNodeWithContentDescription(CLOSE).assertExists()
        advance(LastClipLinger + 2.seconds)
        onNodeWithContentDescription(CLOSE).assertExists()
        onNodeWithText("Could not play this clip").assertExists()
        assertEquals(3, decoder.starts.size)
    }

    @Test
    fun thePhotoTileOpensTheSameSeriesAsTheClipTile() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), reel("b", 2, start), shot("c", 1, start)), shown)
        assertEquals(listOf("a"), shown)
    }

    @Test
    fun closingTheViewerLeavesTheListWhereItWasScrolledMeanwhile() = runPhoneUiTest {
        val scroll = ScrollState(0)
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), mutableListOf(), host = { content ->
            Column(Modifier.fillMaxSize().verticalScroll(scroll).cardList(scroll)) {
                content()
                Spacer(Modifier.height(LIST_PAD))
            }
        })
        val moved = scroll.value + LIST_MOVE_PX
        runBlocking { scroll.scrollTo(moved) }
        onNodeWithContentDescription(CLOSE).performClick()
        advance(CARD_RESIZE_MS.milliseconds * 4)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
        assertEquals(moved, scroll.value)
    }

    @Test
    fun aCardStillGoesFullScreenAfterAnotherCardLeftIt() = runSkikoComposeUiTest(TwoCardWindow) {
        openTwoCards()
        openTile(PHOTO_TILE, index = 1)
        onNodeWithContentDescription(CLOSE).performClick()
        advance(CARD_RESIZE_MS.milliseconds * 4)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
        openTile(PHOTO_TILE, index = 0)
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    private fun ComposeUiTest.openTwoCards() {
        val decks = listOf(listOf(shot("a", 3, start), shot("b", 2, start)), listOf(shot("c", 3, start), shot("d", 2, start), shot("e", 1, start)))
        mainClock.autoAdvance = false
        setContent {
            TileTime(start) {
                MaterialTheme {
                    WithFullScreen(on = true) {
                        Column {
                            decks.forEachIndexed { i, items ->
                                val photos = items.filterIsInstance<SeriesItem.Shot>()
                                val state = elements { photo(photos.last().photo) }
                                val series = remember { TileSeries(items, emptySet()) {} }
                                CardGrid(MediaTiles.views(state), GridKind.DETAIL, photos.last().file, null, series = series)
                            }
                        }
                    }
                }
            }
        }
        advance(CARD_RESIZE_MS.milliseconds * 2)
    }

    @Test
    fun leavingFullScreenWorksOnAPhotoNotFetchedYet() = runPhoneUiTest { assertLeavesFullScreenOn(shot("b", 1, start).copy(file = null)) }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun leavingFullScreenWorksOnAPhotoWithoutASize() = runPhoneUiTest {
        assertLeavesFullScreenOn(shot("b", 1, start).let { it.copy(photo = it.photo.copy(width = 0, height = 0)) })
    }

    @Test
    fun leavingFullScreenWorksOnAClipNotFetchedYet() = runPhoneUiTest { assertLeavesFullScreenOn(reel("b", 1, start).copy(file = null)) }

    private fun ComposeUiTest.assertLeavesFullScreenOn(bare: SeriesItem) {
        openSeries(listOf(shot("a", 2, start), bare), mutableListOf())
        swipe(forward = true)
        onNodeWithContentDescription(CLOSE).performClick()
        advance(1.seconds)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun tappingTheTileShowsTheItemFullScreenAndClosingFliesBackToTheTile() = runPixelPhoneUiTest {
        val cards = CardAmbient(liveDecoder())
        openSeries(listOf(reel("pinch_a", 2, start), reel("pinch_b", 1, start)), mutableListOf(), open = false, cards = cards)
        advance(1.seconds)
        val tile = liveBounds() ?: throw AssertionError("the tile shows no clip")
        onRoot().performTouchInput { click(Offset(tile.center.x.toFloat(), tile.center.y.toFloat())) }
        advance(CARD_RESIZE_MS.milliseconds * 4)
        val full = liveBounds() ?: throw AssertionError("full screen shows no clip")
        assertTrue(full.height > tile.height, "the clip did not grow to full screen: tile $tile, full screen $full")
        onNodeWithContentDescription(CLOSE).performClick()
        val flight = mutableListOf<IntRect?>()
        repeat(LANDING_FRAMES) {
            mainClock.advanceTimeByFrame()
            if (onAllNodesWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) flight += liveBounds()
        }
        assertTrue(flight.size > 1, "the viewer never flew back")
        assertEquals(emptyList(), flight.indices.filter { flight[it] == null }, "the clip was off screen on these frames of the way back")
        val start = flight.first()!!.top
        assertTrue(
            abs(start - full.top) < abs(start - tile.top),
            "the clip jumped to the card instead of flying back: full screen at y ${full.top}, card at y ${tile.top}, first frame at y $start",
        )
        val last = flight.last()!!
        assertTrue(
            abs(last.top - tile.top) <= LANDING_SLACK_PX && abs(last.height - tile.height) <= LANDING_SLACK_PX,
            "the clip landed off its card: card $tile, last frame in the viewer $last",
        )
        onNodeWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    private fun ComposeUiTest.liveBounds(matches: (Color) -> Boolean = ::isLive): IntRect? {
        val frame = screen().captureToImage().toPixelMap()
        var left = frame.width
        var top = frame.height
        var right = -1
        var bottom = -1
        for (x in 0 until frame.width) {
            for (y in 0 until frame.height) {
                if (!matches(frame[x, y])) continue
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x)
                bottom = maxOf(bottom, y)
            }
        }
        return if (right < 0) null else IntRect(left, top, right + 1, bottom + 1)
    }

    @Test
    fun rotatingThePhoneKeepsAPhotoOpenFullScreenOnTheSameItem() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        val registry = mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start)), shown, host = { content ->
            registry.value?.let { CompositionLocalProvider(LocalSaveableStateRegistry provides it) { content() } }
        })
        swipe(forward = true)
        onNodeWithContentDescription(CLOSE).assertExists()

        val saved = registry.value!!.performSave()
        registry.value = null
        advance(FRAME)
        registry.value = SaveableStateRegistry(saved) { true }
        advance(CARD_RESIZE_MS.milliseconds * 2)

        onNodeWithContentDescription(CLOSE).assertExists()
        assertEquals("b", shown.last())
    }

    @Test
    fun swipingFullScreenAwayWhileTheStepStillSpringsLeavesOnTheSteppedItem() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.8f, y), Offset(width * 0.2f, y), durationMillis = 200)
        }
        repeat(STEP_SPRING_FRAMES) { mainClock.advanceTimeByFrame() }
        assertEquals(listOf("a"), shown, "the step landed before the dismiss started")
        onRoot().performTouchInput { swipe(Offset(width * 0.5f, height * 0.3f), Offset(width * 0.5f, height * 0.8f), durationMillis = 200) }
        advance(1.seconds)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
        assertEquals(listOf("a", "b"), shown)
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun escapeLeavesFullScreenAfterTheStageGestureRestartsMidSwipe() = runPhoneUiTest {
        val fontScale = mutableStateOf(1f)
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), mutableListOf(), fontScale = fontScale)
        onRoot().performTouchInput {
            down(Offset(width * 0.8f, height * 0.3f))
            repeat(5) { moveBy(Offset(-width * 0.05f, 0f)) }
        }
        advance(FRAME * 2)
        fontScale.value = 1.3f
        advance(FRAME * 2)
        onRoot().performTouchInput { up() }
        advance(1.seconds)
        press(Key.Escape)
        advance(1.seconds)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
    }

    @Test
    fun anItemBeforeTheOpenOneExpiringKeepsTheOpenItem() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        val posted = openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        swipe(forward = true)
        posted.value = posted.value.drop(1)
        advance(CARD_RESIZE_MS.milliseconds * 2)
        assertEquals(listOf("a", "b"), shown)
        swipe(forward = true)
        assertEquals(listOf("a", "b", "c"), shown)
    }

    @Test
    fun aClipArrivingWhileAPhotoSeriesIsOnFullScreenCanBeSteppedTo() = runPhoneUiTest {
        val cards = CardAmbient(FakeClipDecoder())
        val shown = mutableListOf<String>()
        val posted = openSeries(listOf(shot("a", 3, start), shot("b", 2, start)), shown, cards = cards)
        swipe(forward = true)
        posted.value = posted.value + reel("c", 1, start)
        advance(CARD_RESIZE_MS.milliseconds * 2)
        swipe(forward = true)
        assertEquals(listOf("a", "b", "c"), shown)
    }

    @Test
    fun theOpenItemExpiringShowsTheItemThatTakesItsPlace() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        val posted = openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        swipe(forward = true)
        posted.value = posted.value.filter { it.id != "b" }
        advance(CARD_RESIZE_MS.milliseconds * 2)
        assertEquals(listOf("a", "b", "c"), shown)
    }

    @Test
    fun eachLandedItemIsMarkedViewedOnce() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        swipe(forward = true)
        swipe(forward = true)
        swipe(forward = false)
        assertEquals(listOf("a", "b", "c", "b"), shown)
    }

    @Test
    fun aTapInTheViewerDoesNotReachTheCardUnderIt() = runPhoneUiTest {
        var cardClicks = 0
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), mutableListOf(), onCardClick = { cardClicks += 1 })
        tap()
        assertEquals(0, cardClicks)
    }

    @Test
    fun steppingInFullScreenStaysFullScreen() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        swipe(forward = true)
        assertEquals(listOf("a", "b"), shown)
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    @Test
    fun horizontalSwipesPageForwardAndBackWithThePinnedControls() = runPhoneUiTest {
        val shown = mutableListOf<String>()
        openSeries(listOf(shot("a", 3, start), shot("b", 2, start), shot("c", 1, start)), shown)
        val controls = listOf(VIEWER_DOTS, VIEWER_SHARE, VIEWER_CLOSE)
        val before = controls.map { onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
        swipe(forward = true)
        swipe(forward = true)
        swipe(forward = false)
        assertEquals(listOf("a", "b", "c", "b"), shown)
        assertEquals(before, controls.map { onNodeWithTag(it).fetchSemanticsNode().boundsInRoot })
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    private fun ComposeUiTest.photoAt() = onNodeWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun openPager() = checkNotNull(checkNotNull(mediaScreen).opened.first().screenPager)

    @Test
    fun aTapOnAPhotoOnAPhoneLeavesTheControlsInPlace() = runPhoneUiTest {
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), mutableListOf())
        val controls = listOf(VIEWER_HEADER, VIEWER_PANEL, VIEWER_CLOSE)
        repeat(2) {
            onRoot().performTouchInput { click(center) }
            advance(1.seconds)
            controls.forEach { onNodeWithTag(it).assertIsDisplayed() }
        }
    }

    @Test
    fun aDragOnTheRowOfPreviewsLeavesTheLargePhotoAndSettlesOnThePostUnderTheFinger() = runPhoneUiTest {
        openSeries(List(12) { shot("p$it", 20 - it, start) }, mutableListOf())
        val post = with(density) { 48.dp.toPx() }
        onNodeWithTag(VIEWER_DOTS).performTouchInput {
            down(center)
            moveBy(Offset(-viewConfiguration.touchSlop - 1f, 0f))
            repeat(8) { moveBy(Offset(-post / 2, 0f), delayMillis = 16) }
        }
        onNodeWithTag(VIEWER_DOTS).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "5 / 12"))
        assertEquals(0, openPager().currentPage)
        onNodeWithTag(VIEWER_DOTS).performTouchInput { up() }
        advance(2.seconds)
        assertEquals(4, openPager().currentPage)
        onNodeWithTag(VIEWER_DOTS).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "5 / 12"))
    }

    @Test
    fun aTapOnAFarPreviewOpensItsPost() = runPhoneUiTest {
        openSeries(List(12) { shot("p$it", 20 - it, start) }, mutableListOf())
        val slim = with(density) { 48.dp.toPx() }
        val wide = with(density) { 72.dp.toPx() }
        onNodeWithTag(VIEWER_DOTS).performTouchInput { click(Offset(wide + slim * 2.4f, centerY)) }
        advance(2.seconds)
        assertEquals(3, openPager().currentPage)
        onNodeWithTag(VIEWER_DOTS).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 / 12"))
    }

    private fun painted(name: String, color: Color): String {
        val file = File.createTempFile(name, ".png").apply { deleteOnExit() }
        val picture = BufferedImage(30, 40, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until picture.width) for (y in 0 until picture.height) picture.setRGB(x, y, color.toArgb())
        ImageIO.write(picture, "png", file)
        return file.path
    }

    private fun ComposeUiTest.openRedThenGreenAndBlueAt(blue: Int) {
        val files = MutableList(7) { painted("passed", Color.Green) }
        files[0] = painted("left", Color.Red)
        files[blue] = painted("picked", Color.Blue)
        val posts = files.mapIndexed { i, file ->
            val post = shot("p$i", 20 - i, start)
            post.copy(file = file, photo = post.photo.copy(width = 300, height = 400))
        }
        openSeries(posts, mutableListOf())
        advanceUntil {
            val seen = onRoot().captureToImage().toPixelMap()
            seen[seen.width / 2, seen.height * 2 / 5] == Color.Red && Color.Blue in rowColors(seen)
        }
    }

    private fun ComposeUiTest.rowColors(seen: PixelMap): Set<Color> {
        val row = onNodeWithTag(VIEWER_DOTS).fetchSemanticsNode().boundsInRoot
        return (row.left.toInt() until row.right.toInt()).mapTo(mutableSetOf()) { seen[it, row.top.toInt() + 8] }
    }

    private fun ComposeUiTest.fadeFrames(frames: Int, eachFrame: () -> Unit = {}): List<List<Color>> = List(frames) {
        eachFrame()
        advance(FRAME)
        val seen = onRoot().captureToImage().toPixelMap()
        listOf(0.1f, 0.5f, 0.9f).map { seen[(seen.width * it).toInt(), seen.height * 2 / 5] }
    }

    private fun assertFadesOnTheSpot(frames: List<List<Color>>) {
        val looks = frames.map { points -> points.map { "%.2f/%.2f/%.2f".format(it.red, it.green, it.blue) } }.joinToString("\n")
        assertTrue(frames.all { it.toSet().size == 1 }, "the photo slid:\n$looks")
        val middle = frames.map { it[1] }
        assertTrue(middle.all { it.green < 0.1f }, "a post between showed:\n$looks")
        assertTrue(middle.all { it.red + it.blue > 0.95f }, "the screen dimmed:\n$looks")
        assertTrue(middle.zipWithNext().all { (was, now) -> now.blue - was.blue in -0.01f..0.2f }, "the photo cut:\n$looks")
        assertEquals(Color.Red to Color.Blue, middle.first() to middle.last(), looks)
    }

    @Test
    fun aTapOnAFarPreviewFadesToItsPostOnTheSpotInsteadOfCuttingToIt() = runPhoneUiTest {
        openRedThenGreenAndBlueAt(3)
        val slim = with(density) { 48.dp.toPx() }
        val wide = with(density) { 72.dp.toPx() }
        onNodeWithTag(VIEWER_DOTS).performTouchInput { click(Offset(wide + slim * 2.4f, centerY)) }
        assertFadesOnTheSpot(fadeFrames(20))
    }

    @Test
    fun aTapOnTheNextPreviewFadesInsteadOfSliding() = runPhoneUiTest {
        openRedThenGreenAndBlueAt(1)
        onNodeWithTag(VIEWER_DOTS).performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        assertFadesOnTheSpot(fadeFrames(20))
    }

    @Test
    fun aScrubHeldStillFadesToThePostUnderTheFinger() = runPhoneUiTest {
        openRedThenGreenAndBlueAt(4)
        val post = with(density) { 48.dp.toPx() }
        onNodeWithTag(VIEWER_DOTS).performTouchInput {
            down(center)
            moveBy(Offset(-viewConfiguration.touchSlop - 1f, 0f))
            repeat(8) { moveBy(Offset(-post / 2, 0f), delayMillis = 16) }
        }
        assertFadesOnTheSpot(fadeFrames(30))
        assertEquals(4, openPager().currentPage)
        onNodeWithTag(VIEWER_DOTS).performTouchInput { up() }
        advance(2.seconds)
        assertEquals(4, openPager().currentPage)
    }

    @Test
    fun aSwipeDuringAFadeCarriesTheRisingPhotoWithoutAJump() = runPhoneUiTest {
        openRedThenGreenAndBlueAt(3)
        onNodeWithTag(VIEWER_DOTS).performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        fadeFrames(4)
        val at = mutableListOf<Float>()
        onRoot().performTouchInput { down(Offset(width * 0.8f, height * 0.3f)) }
        val frames = fadeFrames(14) {
            onRoot().performTouchInput { moveBy(Offset(-width * 0.04f, 0f)) }
            at += openPager().run { currentPage + currentPageOffsetFraction }
        }
        val left = frames.map { it[0] }
        assertTrue(left.zipWithNext().all { (was, now) -> now.red - was.red in -0.2f..0.01f }, "the photo being left cut: ${left.map { it.red }}")
        assertTrue(left.first().red > 0.2f && left.last().red == 0f, "the fade did not run under the swipe: ${left.map { it.red }}")
        assertTrue(at.zipWithNext().all { (was, now) -> now - was in -0.01f..0.1f } && at.last() > 3.2f, "the page jumped: $at")
        onRoot().performTouchInput { up() }
        advance(2.seconds)
        assertEquals(4, openPager().currentPage)
    }

    @Test
    fun aScreenReaderPicksAPostOnTheRow() = runPhoneUiTest {
        openSeries(List(12) { shot("p$it", 20 - it, start) }, mutableListOf())
        onNodeWithTag(VIEWER_DOTS).performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        advance(2.seconds)
        assertEquals(3, openPager().currentPage)
        onNodeWithTag(VIEWER_DOTS).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 / 12"))
    }

    @Test
    fun shareLiesAtTheRightEdgeUnderTheThumbBesideTheRowOfPreviews() = runPhoneUiTest {
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), mutableListOf())
        val window = onRoot().fetchSemanticsNode().boundsInRoot
        val share = onNodeWithTag(VIEWER_SHARE).fetchSemanticsNode().boundsInRoot
        val row = onNodeWithTag(VIEWER_DOTS).fetchSemanticsNode().boundsInRoot
        val dp = density.density
        assertEquals(window.right - 12 * dp, share.right, dp, "share is at $share in $window")
        assertEquals(window.bottom - 16 * dp, row.bottom, dp, "the row is at $row in $window")
        assertEquals(row.center.y, share.center.y, dp, "share at $share is not level with the row at $row")
        assertTrue(row.right <= share.left, "the row at $row lies under share at $share")
    }

    @Test
    fun aPulledPhotoFollowsTheFingerBothWaysAndAShortPullReturns() = runPhoneUiTest {
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), mutableListOf())
        val rest = photoAt()
        val from = Offset(180f, 300f)
        onRoot().performTouchInput { down(from) }
        for (step in 1..10) {
            onRoot().performTouchInput { moveTo(from + Offset(3f * step, -6f * step), delayMillis = 32) }
            advance(FRAME)
        }
        val pulled = photoAt()
        assertTrue(pulled.center.x > rest.center.x + 10f && pulled.center.y < rest.center.y - 20f, "from $rest to $pulled")
        assertTrue(pulled.width < rest.width, "the pulled photo keeps its size")
        advance(1.seconds)
        onRoot().performTouchInput { up() }
        advance(1.seconds)
        assertEquals(rest, photoAt())
    }

    @Test
    fun anEndedClipSlidesToTheNextPostInsteadOfJumping() = runPhoneUiTest {
        val end = CompletableDeferred<Unit>()
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), mutableListOf(), cards = CardAmbient(FakeClipDecoder(endsOn = end)))
        val pager = openPager()
        assertEquals(0, pager.currentPage)
        val between = mutableListOf<Float>()
        end.complete(Unit)
        repeat(120) {
            advance(FRAME)
            pager.position.takeIf { it > 0.05f && it < 0.95f }?.let(between::add)
        }
        assertEquals(1, pager.currentPage)
        assertTrue(between.size >= 5, "the next post came in ${between.size} frames: $between")
    }

    @Test
    fun aTapOnTheMeterOfAClipThatEndedPlaysItInTheViewerInsteadOfFreezing() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        advanceUntilTheReplayGlyphShows()
        val starts = decoder.starts.size
        val meter = meter()
        onRoot().performTouchInput { click(Offset(meter.left + meter.width * 0.25f, meter.center.y)) }
        advance(1.seconds)

        assertTrue(decoder.starts.size > starts, "the clip did not start again in the viewer")
        assertNull(decoder.pauses.getValue("b.mp4").value, "the clip is held instead of playing from the tapped point")
    }

    @Test
    fun swipingDownInFullScreenLeavesTheViewer() = runPhoneUiTest {
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), mutableListOf())
        onRoot().performTouchInput { swipe(Offset(width * 0.5f, height * 0.3f), Offset(width * 0.5f, height * 0.8f), durationMillis = 200) }
        advance(CARD_RESIZE_MS.milliseconds * 3)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
    }

    @Test
    fun theClipSlidInFromAPhotoKeepsItsPictureOnEveryFrameAfterItLands() = runPixelPhoneUiTest {
        val still = ImageBitmap(8, 8).apply { Canvas(this).drawRect(0f, 0f, 8f, 8f, Paint().apply { color = Color.Magenta }) }
        val cards = CardAmbient(FakeClipDecoder(still = { still }))
        openSeries(listOf(shot("landing_photo", 2, start), reel("landing_clip", 1, start)), mutableListOf(), cards = cards)
        advance(1.seconds)
        val probe = Offset(0.5f, 0.5f)
        onRoot().performTouchInput {
            val y = height * probe.y
            swipe(Offset(width * 0.8f, y), Offset(width * 0.2f, y), durationMillis = 200)
        }
        val clipShown = List(LANDING_FRAMES) {
            mainClock.advanceTimeByFrame()
            val frame = screen().captureToImage().toPixelMap()
            val pixel = frame[(frame.width * probe.x).toInt(), (frame.height * probe.y).toInt()]
            pixel.red > 0.8f && pixel.green < 0.1f && pixel.blue > 0.8f
        }
        val covered = clipShown.indexOf(true)
        assertTrue(covered >= 0, "the clip never covered the frame")
        assertEquals(List(LANDING_FRAMES - covered) { true }, clipShown.drop(covered))
    }

    private fun liveDecoder() = FakeClipDecoder(
        still = { solid(Color.Magenta) },
        frame = { solid(Color.Green) },
        playhead = Duration.ZERO,
        length = 10.seconds,
        mutedShows = true,
    )

    private fun countingDecoder() = FakeClipDecoder(playhead = Duration.ZERO, length = 10.seconds, mutedShows = true)

    @Test
    fun steppingBackToTheFirstClipStartsItOnce() = runPhoneUiTest {
        val decoder = countingDecoder()
        val cards = CardAmbient(decoder)
        openSeries(listOf(reel("a", 3, start), reel("b", 2, start), reel("c", 1, start)), mutableListOf(), cards = cards)
        advance(1.seconds)
        swipe(forward = true)
        advance(1.seconds)
        swipe(forward = true)
        advance(1.seconds)
        swipe(forward = false)
        advance(1.seconds)
        swipe(forward = false)
        advance(3.seconds)
        assertEquals(listOf("a.mp4", "b.mp4", "c.mp4", "b.mp4", "a.mp4"), decoder.loudFiles.toList())
    }

    @Test
    fun openingFromTheTileKeepsTheClipPlayingOnEveryFrame() = runPixelPhoneUiTest {
        assertClipStaysLive(open = false) {
            val tile = checkNotNull(liveBounds()) { "the tile shows no clip" }
            onRoot().performTouchInput { click(Offset(tile.center.x.toFloat(), tile.center.y.toFloat())) }
        }
    }

    @Test
    fun theOpenTileStaysTheSameTileWhileOthersMove() = runPhoneUiTest {
        val widgets = mutableStateOf(MediaTiles)
        openSeries(listOf(shot("a", 2, start), shot("b", 1, start)), mutableListOf(), widgets = widgets)
        val screen = checkNotNull(mediaScreen)
        assertTrue(screen.opened.any { it.phase.fullScreen }, "the tile did not open")
        val ahead = tile(WidgetKind.CLIPS, Place(col = 2, row = 0, cols = 2, rows = 1), onMissing = OnMissing.ON_MISSING_DIM).copy(id = "ahead")
        widgets.value = listOf(ahead) + MediaTiles
        advance(CARD_RESIZE_MS.milliseconds * 4)
        assertTrue(screen.opened.any { it.phase.fullScreen }, "a tile inserted before the open one closed it")
        widgets.value = MediaTiles
        advance(CARD_RESIZE_MS.milliseconds * 4)
        assertTrue(screen.opened.any { it.phase.fullScreen }, "a tile removed before the open one closed it")
    }

    @Test
    fun leavingFullScreenKeepsTheClipPlayingOnEveryFrame() = runPixelPhoneUiTest {
        assertClipStaysLive(open = true) { onNodeWithContentDescription(CLOSE).performClick() }
    }

    @Test
    fun closingAPlayingFullscreenClipKeepsItsPlayerNodeInTheSameHost() = runPhoneUiTest {
        val decoder = liveDecoder()
        openSeries(listOf(reel("live_a", 2, start), reel("live_b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        advance(1.seconds)
        val player = onNodeWithTag("clip_player", useUnmergedTree = true).fetchSemanticsNode()
        val parent = player.layoutInfo.parentInfo
        val screen = checkNotNull(mediaScreen)
        var flying = 0
        onNodeWithContentDescription(CLOSE).performClick()
        repeat(LANDING_FRAMES) {
            mainClock.advanceTimeByFrame()
            if (screen.flying || screen.opened.any { it.phase.fullScreen }) {
                flying++
                val current = onNodeWithTag("clip_player", useUnmergedTree = true).fetchSemanticsNode()
                assertEquals(player.id, current.id, "the player node was recreated on close frame $it")
                assertTrue(parent === current.layoutInfo.parentInfo, "the player moved to another host on close frame $it")
            }
        }
        assertTrue(flying > 1, "the close did not fly")
        assertTrue(!screen.flying && screen.opened.none { it.phase.fullScreen }, "the close did not land")
        assertEquals(1, decoder.starts.size, "the decoder restarted during close")
    }

    @Test
    fun swipingFullScreenAwayKeepsTheClipPlayingOnEveryFrame() = runPixelPhoneUiTest {
        assertClipStaysLive(open = true) {
            onRoot().performTouchInput { swipe(Offset(width * 0.5f, height * 0.3f), Offset(width * 0.5f, height * 0.8f), durationMillis = 200) }
        }
    }

    private fun ComposeUiTest.assertClipStaysLive(open: Boolean, move: ComposeUiTest.() -> Unit) {
        val decoder = liveDecoder()
        val cards = CardAmbient(decoder)
        openSeries(listOf(reel("live_a", 2, start), reel("live_b", 1, start)), mutableListOf(), open = open, cards = cards)
        advance(1.seconds)
        move()
        var landed = false
        val panelTop = screen().fetchSemanticsNode().boundsInRoot.bottom.toInt() - PANEL_ROOM
        val flight = mutableListOf<PixelMap>()
        var startsInFlight = 0
        repeat(LANDING_FRAMES) {
            mainClock.advanceTimeByFrame()
            landed = landed || onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().isEmpty()
            if (!landed) {
                flight += screen().captureToImage().toPixelMap()
                startsInFlight = decoder.starts.size
            }
        }
        advance(1.seconds)
        val stills = flight.indices.filter { flight[it].count(::isStill, rows = panelTop) > 0 }
        assertTrue(stills.isEmpty(), "the clip's still showed through on frames $stills of the flight")
        val gone = flight.indices.filter { flight[it].count(::isLive) == 0 }
        assertTrue(gone.isEmpty(), "the clip showed no picture on frames $gone of the flight")
        assertTrue(startsInFlight <= 1, "the clip's player started anew during the flight: $startsInFlight starts")
        if (open) {
            assertEquals(1, startsInFlight, "the clip's player was not running in the viewer")
        } else {
            assertEquals(1, decoder.starts.size, "the clip's player started anew")
        }
    }

    private fun ComposeUiTest.screen() = onAllNodes(isRoot())[0]

    private fun PixelMap.count(matches: (Color) -> Boolean, rows: Int = height): Int {
        var found = 0
        for (x in 0 until width) for (y in 0 until rows) if (matches(this[x, y])) found++
        return found
    }

    private fun isLive(pixel: Color) = pixel.red < 0.1f && pixel.green > 0.9f && pixel.blue < 0.1f

    private fun isLeftFrame(pixel: Color) = pixel.red > 0.9f && pixel.green < 0.1f && pixel.blue < 0.1f

    private fun isStill(pixel: Color) = pixel.red > 0.8f && pixel.green < 0.1f && pixel.blue > 0.8f

    @Test
    fun aPausedClipKeepsItsPlayDiscUntilItResumes() = runPixelPhoneUiTest {
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(liveDecoder()))
        val clip = clipFrame()
        pause()
        advance(3.seconds)
        fun glyphPixels(): Int {
            val image = onRoot().captureToImage().toPixelMap()
            var tinted = 0
            val center = clip.center
            for (x in center.x.toInt() - 20..center.x.toInt() + 20) {
                for (y in center.y.toInt() - 20..center.y.toInt() + 20) {
                    val pixel = image[x, y]
                    if (!isLive(pixel) && !isStill(pixel)) tinted++
                }
            }
            return tinted
        }
        assertTrue(glyphPixels() > 0, "the paused clip lost its play glyph")
        press(Key.Spacebar)
        advance(1.seconds)
        assertEquals(0, glyphPixels())
    }

    @Test
    fun theFullScreenSeriesProgressStaysVisibleWhilePlaying() = runPixelPhoneUiTest {
        val decoder = FakeClipDecoder(playhead = 5.seconds, length = 10.seconds, frame = { solid(Color.Green) })
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        advance(4.seconds)
        val image = onRoot().captureToImage().toPixelMap()
        val meter = meter()
        val x = (meter.left + meter.width / 4).toInt()
        val brightest = (meter.top.toInt() until meter.bottom.toInt()).map { image[x, it] }.maxBy { it.red + it.green + it.blue }
        assertTrue(minOf(brightest.red, brightest.green, brightest.blue) >= 0.65f, "the progress bar faded: $brightest")
    }

    @Test
    fun aSingleFailedClipShowsItsMessageAndStaysOpen() = runPhoneUiTest {
        val decoder = FakeClipDecoder(fails = true)
        openSeries(listOf(reel("a", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        advance(LastClipLinger + 2.seconds)
        onNodeWithText("Could not play this clip").assertExists()
        onNodeWithContentDescription(CLOSE).assertExists()
        assertEquals(1, decoder.starts.size)
    }

    @Test
    fun spaceOnAnEndedClipReplaysItAndCancelsTheClose() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        advance(FRAME * 4)
        stage().assert(SemanticsMatcher("offers play") { it.config[SemanticsActions.OnClick].label == "Play" })
        press(Key.Spacebar)
        advance(LastClipLinger + 1.seconds)
        onNodeWithContentDescription(CLOSE).assertExists()
        assertEquals(2, decoder.starts.size)
        assertEquals(Duration.ZERO, decoder.starts.last() ?: Duration.ZERO)
        assertNull(decoder.pauses.getValue("b.mp4").value)
    }

    @Test
    fun theLastFullScreenClipClosesTheWholeViewerAfterOneLinger() = runPhoneUiTest {
        val end = CompletableDeferred<Unit>()
        val decoder = FakeClipDecoder(endsOn = end, playhead = 5.seconds, length = 10.seconds)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        advance(1.seconds)
        end.complete(Unit)
        advance(FRAME * 4)
        advance(LastClipLinger - 1.seconds)
        onNodeWithContentDescription(CLOSE).assertExists()
        advance(2.seconds)
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
    }

    @Test
    fun touchingTheEndedClipCancelsTheCloseBeforeRelease() = runPhoneUiTest {
        val decoder = FakeClipDecoder(endingPlays = 1, playhead = 5.seconds, length = 10.seconds)
        openSeries(listOf(shot("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        val bounds = stage().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(bounds.center) }
        advance(LastClipLinger + 1.seconds)
        onNodeWithContentDescription(CLOSE).assertExists()
        onRoot().performTouchInput { up() }
        advance(LastClipLinger + 1.seconds)
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    @Test
    fun aFileArrivingWhileTheClipIsOpenEnablesPauseAndSeek() = runPhoneUiTest {
        val decoder = FakeClipDecoder(playhead = 2.seconds, length = 10.seconds)
        val item = reel("a", 1, start)
        val posted = openSeries(listOf(shot("photo", 2, start), item.copy(file = null)), mutableListOf(), cards = CardAmbient(decoder))
        press(Key.PageDown)
        posted.value = posted.value.map { if (it.id == item.id) item else it }
        advance(1.seconds)
        pause()
        assertEquals(2.seconds, decoder.pauses.getValue("a.mp4").value)
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        advance(1.seconds)
        assertEquals(7.seconds, decoder.pauses.getValue("a.mp4").value)
    }

    @Test
    fun aTapOnTheMeterSeeksAPausedClipToThatPosition() = runPhoneUiTest {
        val decoder = seekDecoder(2.seconds)
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        advance(3.seconds)
        pause()
        advance(FRAME)
        val paused = decoder.pauses.getValue("a.mp4")
        assertEquals(2.seconds, paused.value)
        val meter = meter()
        onRoot().performTouchInput { click(Offset(meter.left + meter.width * 0.75f, meter.center.y)) }
        advance(1.seconds)
        val at = paused.value
        assertTrue(at != null && at > 7.seconds && at < 8.seconds, "paused at $at")
    }

    @Test
    fun aPlayingClipSeeksWhenTheMeterIsDraggedAndKeepsPlayingOnRelease() = runPhoneUiTest {
        val decoder = seekDecoder(2.seconds)
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        advance(3.seconds)
        val paused = decoder.pauses.getValue("a.mp4")
        val meter = meter()
        dragAcross(meter.left + meter.width * 0.25f, meter.center.y, meter.left + meter.width * 0.75f, meter.center.y)
        advance(1.seconds)
        assertNull(paused.value, "the clip stayed paused after the meter was released")
        assertTrue(decoder.starts.size <= 2, "starts ${decoder.starts}")
    }

    @Test
    fun theMeterIsAtLeast48dpTallToTouch() = runPhoneUiTest {
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), mutableListOf(), cards = CardAmbient(seekDecoder(2.seconds)))
        advance(FRAME)
        assertTrue(meter().height >= 48 * density.density, "meter height ${meter().height}")
    }

    @Test
    fun aTapOnTheFormerBottomEdgeZoneDoesNotSeekAPausedClip() = runPixelPhoneUiTest {
        val decoder = seekDecoder(2.seconds)
        openSeries(listOf(reel("a", 2, start), shot("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        advance(3.seconds)
        pause()
        advance(FRAME)
        val paused = decoder.pauses.getValue("a.mp4")
        assertEquals(2.seconds, paused.value)
        val frame = clipFrame()
        onRoot().performTouchInput { click(Offset(frame.left + frame.width * 0.75f, frame.bottom - 4f)) }
        advance(1.seconds)
        val at = paused.value
        assertTrue(at == null || at == 2.seconds, "the edge tap seeked to $at")
    }

    @Test
    fun aSecondFingerTappingTheClipWhileTheMeterIsDraggedToTheEndKeepsItPaused() = runPhoneUiTest {
        val decoder = seekDecoder(2.seconds)
        val shown = mutableListOf<String>()
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), shown, cards = CardAmbient(decoder))
        advance(3.seconds)
        pause()
        advance(FRAME)
        val meter = meter()
        onRoot().performTouchInput {
            down(0, Offset(meter.left + meter.width * 0.7f, meter.center.y))
            down(1, Offset(width * 0.85f, height * 0.15f))
            moveTo(0, Offset(meter.right + 20f, meter.bottom), delayMillis = 160)
            up(0)
            moveTo(1, Offset(width * 0.85f, height * 0.15f), delayMillis = 19)
            up(1)
        }
        advance(1.seconds)
        onRoot().performTouchInput { click(Offset(meter.left + meter.width * 0.6f, meter.center.y)) }
        advance(1.seconds)
        assertNotNull(decoder.pauses.getValue("a.mp4").value, "the clip resumed")
        assertEquals(listOf("a"), shown)
    }

    @Test
    fun twitchyTouchesThatStartOnTheMeterOfAPausedClipOnlySeekItAndNeverTurnOrCloseTheViewer() =
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(twitchyTouches(METER_TOUCHES))) {
            val seed = twitchySeed(METER_SEED)
            val random = Random(seed)
            val decoder = seekDecoder(2.seconds)
            val shown = mutableListOf<String>()
            openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), shown, cards = CardAmbient(decoder))
            advance(3.seconds)
            pause()
            advance(FRAME)
            val paused = decoder.pauses.getValue("a.mp4")
            var slop = 0f
            onRoot().performTouchInput { slop = viewConfiguration.touchSlop }
            val figureReach = with(density) { 24.dp.toPx() }
            var figureTaps = 0
            repeat(twitchyTouches(METER_TOUCHES)) { touch ->
                val film = meter()
                val playhead = film.left + film.width * (checkNotNull(paused.value) / 10.seconds).toFloat()
                val gesture = twitch(onRoot(), random, PhoneWindow.width * 0.5f, origin = film)
                advance(FRAME * random.nextInt(1, 30))
                val what = "touch $touch of seed $seed, ${gesture.text}, the figure at $playhead"
                assertTrue(onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().isNotEmpty(), "viewer closed after $what")
                assertEquals(listOf("a"), shown, "page turned after $what")
                val at = paused.value
                if (abs(gesture.start.x - playhead) <= figureReach && gesture.farthest <= slop) {
                    assertNull(at, "a tap on the figure left the clip paused after $what")
                    figureTaps++
                    pause()
                    advance(FRAME)
                } else {
                    assertTrue(at != null && at >= Duration.ZERO && at <= 10.seconds, "paused at $at after $what")
                }
            }
            assertTrue(figureTaps > 0 || seed != METER_SEED, "no touch of seed $seed tapped the figure")
        }

    @Test
    fun returningToAClipRestoresItsPositionAndPauseState() = runPhoneUiTest {
        val decoder = FakeClipDecoder(playhead = 3.seconds, length = 20.seconds)
        openSeries(listOf(reel("a", 2, start), reel("b", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        pause()
        press(Key.DirectionRight)
        assertEquals(8.seconds, decoder.pauses.getValue("a.mp4").value)
        press(Key.PageDown)
        press(Key.PageUp)
        assertEquals(8.seconds, decoder.starts.last())
        assertEquals(8.seconds, decoder.pauses.getValue("a.mp4").value)
        press(Key.Spacebar)
        assertNull(decoder.pauses.getValue("a.mp4").value)
        press(Key.PageDown)
        press(Key.PageUp)
        assertEquals(8.seconds, decoder.starts.last())
        assertNull(decoder.pauses.getValue("a.mp4").value)
    }

    @Test
    fun aReopenedClipPlaysOnFromTheFrameItWasClosedOn() = runPhoneUiTest {
        val decoder = FakeClipDecoder(playhead = 3.seconds, length = 20.seconds, showsSeeks = true)
        openSeries(listOf(reel("a", 1, start)), mutableListOf(), cards = CardAmbient(decoder))
        onRoot().performKeyInput { pressKey(Key.Spacebar) }
        advance(1.seconds)
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        advance(1.seconds)
        onNodeWithContentDescription(CLOSE).performClick()
        advance(1.seconds)
        onNodeWithContentDescription("Clip").performClick()
        advance(1.seconds)
        assertEquals(8.seconds, decoder.starts.last())
        assertNull(decoder.pauses.getValue("a.mp4").value)
    }

    @Test
    fun arrowsSeekClipsAndShiftArrowsAndPageKeysSwitchItems() = runPhoneUiTest {
        val decoder = FakeClipDecoder(playhead = 2.seconds, length = 20.seconds)
        val shown = mutableListOf<String>()
        openSeries(listOf(reel("a", 3, start), shot("b", 2, start), reel("c", 1, start)), shown, cards = CardAmbient(decoder))
        pause()
        press(Key.DirectionRight)
        assertEquals(7.seconds, decoder.pauses.getValue("a.mp4").value)
        press(Key.DirectionLeft)
        assertEquals(2.seconds, decoder.pauses.getValue("a.mp4").value)
        press(Key.DirectionLeft)
        assertEquals(Duration.ZERO, decoder.pauses.getValue("a.mp4").value)
        stage().performKeyInput {
            keyDown(Key.ShiftLeft)
            pressKey(Key.DirectionRight)
            keyUp(Key.ShiftLeft)
        }
        advance(1.seconds)
        press(Key.DirectionRight)
        press(Key.PageUp)
        press(Key.PageUp)
        press(Key.PageDown)
        assertEquals(listOf("a", "b", "c", "b", "a", "b"), shown)
    }

    private companion object {
        const val LANDING_FRAMES = 90
        const val PANEL_ROOM = 124
        const val SLOW_SWIPE_MOVES = 30
        const val CANCELLED_DRAG_MOVES = 8
        const val SEEK_HOLD_FRAMES = 10
        const val STEPS = 12
        const val SLIDE_TOLERANCE = 0.1f
        const val METER_TOUCHES = 120
        const val METER_SEED = 20261126
        const val CLOSE = "Close"
        const val PHOTO_TILE = "Photo"
        const val CLIP_TILE = "Clip"
        const val NEXT = "Next"
        const val PREVIOUS = "Previous"
        val FRAME = 16.milliseconds
        val TwoCardWindow = Size(360f, 800f)
        val MediaTiles = listOf(
            tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)).copy(id = "photos"),
        )

        const val LANDING_SLACK_PX = 12
        const val LIST_MOVE_PX = 300
        val LIST_PAD = 2000.dp

        fun solid(color: Color) = ImageBitmap(8, 8).apply { Canvas(this).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color }) }
    }
}
