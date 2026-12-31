package app.fresence.card.media.unfold

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.MediaStage
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.NOT_DOWNLOADED_TAG
import app.fresence.card.media.Registers
import app.fresence.card.media.SeriesStill
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.card.media.VIEWER_SHARE_ANSWER
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.ClipStills
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.OwnPostActions
import app.fresence.card.tile.POST_RING_AGE
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.ShareReply
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.providesWithMedia
import app.fresence.media.ClipDecoder
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.thumbhash.argbToThumbHash
import app.fresence.uikit.Answer
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.runComposeUiTest
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.Clip
import fresence.content.v1.Photo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val WIDTH = 400
private const val PILL = 28
private const val THUMB = 88
private const val ROW_AND_GAP = THUMB + 8
private const val INSET = 12
private const val MEDIA = WIDTH - 2 * INSET
private const val BAR = 56f
private const val FRAME = 16L
private const val SLIDE_FRAMES = 40
private const val SCREEN = "screen"
private const val DWELL_PASSED = 100L
private const val ARROW_ZONE = 36f

private const val NEIGHBOUR_LEFT = 600
private const val NEIGHBOUR = "neighbour"
private const val OTHER_TILE_TOP = 100
private const val SIDE = 64
private const val BLEND_ERROR = 0.06f

private fun tallFrame() = ImageBitmap(90, 160)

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
    private var gone by mutableStateOf<String?>(null)
    private var neighbourClicks = 0
    private var otherTile: TileOpening? = null
    private var listScrolled = 0f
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
    fun aClickOutsideTheCardClosesWhatLiesOverThePhotoBeforeTheViewer() = runComposeUiTest {
        open(wide)
        val popup = checkNotNull(screen).popup
        popup.close = { popup.close = null }

        clickAt(Offset(900f, 700f))

        assertNull(popup.close)
        onNodeWithTag(CARD_MEDIA_PHOTO).assertExists()

        clickAt(Offset(900f, 700f))

        assertClosed()
    }

    @Test
    fun escStillClosesTheViewerAfterAClickOnAnotherPlayingTile() = runComposeUiTest {
        var tileCloses = 0
        val playing = SeriesPlayback("other", { 0 }, { 1 }, true, { false }, {}, { false }) {}
        otherTile = TileOpening(DpSize(PILL.dp, PILL.dp), series = playing, items = listOf(wide)) { tileCloses++ }
        open(square, wide)

        clickAt(Offset(NEIGHBOUR_LEFT + PILL / 2f, OTHER_TILE_TOP + PILL / 2f))
        onNodeWithTag(CARD_MEDIA_PHOTO).assertExists()
        assertTrue(playing.paused)
        press(Key.Escape)

        assertClosed()
        assertEquals(0, tileCloses)
    }

    @Test
    fun theCardEasesToTheShorterPhotoWhenAnEndedClipFlips() = runComposeUiTest {
        open(squareHashedClip(), wide, decoder = TallStill(), stills = decodedTallStill())
        val clip = photo()
        assertTrue(clip.height > MEDIA * 1.7f, "$clip")
        mainClock.autoAdvance = false

        runOnIdle { checkNotNull(place.viewer).playbacks.getValue("clip").finish() }
        val slid = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            photo().bottom
        }

        assertTrue(slid.zipWithNext().all { (before, after) -> after <= before + 1f }, "$slid")
        assertNoJump(listOf(clip.bottom) + slid, clip.height - MEDIA / 2f)
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals("wide", place.viewer?.shown?.id)
        assertEquals(MEDIA / 2f, photo().height, 1f)
    }

    @Test
    fun theCardDoesNotJumpWhenAPostIsDeletedAndWhenItComesBack() = runComposeUiTest {
        open(tall, wide)
        val two = photo().bottom
        mainClock.autoAdvance = false
        fun bottomsAfter(change: () -> Unit): List<Float> {
            runOnIdle(change)
            return List(SLIDE_FRAMES) {
                mainClock.advanceTimeBy(FRAME)
                photo().bottom
            }
        }

        val deleted = bottomsAfter { gone = "tall" }
        val one = PILL + MEDIA / 2f
        assertEquals(one, deleted.last(), 1f)
        assertNoJump(listOf(two) + deleted, two - one)

        val back = bottomsAfter { gone = null }
        assertEquals(one + ROW_AND_GAP, back.last(), 1f)
        assertNoJump(listOf(one) + back, ROW_AND_GAP.toFloat())
    }

    private fun assertNoJump(bottoms: List<Float>, way: Float) {
        val steps = bottoms.zipWithNext { before, after -> abs(after - before) }
        assertTrue(steps.max() < way / 4, "the card jumped by ${steps.max()} of $way: $bottoms")
    }

    @Test
    fun theClipPictureFollowsTheFrameWhileAPhotoFlipsToIt() = runComposeUiTest {
        open(tall, squareHashedClip(), decoder = TallStill(), stills = decodedTallStill())
        fun picture() = onNodeWithTag(MEDIA_ZOOM_TAG).fetchSemanticsNode().size
        mainClock.autoAdvance = false

        checkNotNull(place.viewer).flipTo(1)
        repeat(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            assertEquals("clip", place.viewer?.media?.itemId)
            assertEquals(photo().height, picture().height.toFloat(), 2f)
        }
        mainClock.autoAdvance = true
        waitForIdle()

        assertEquals(IntSize(MEDIA, MEDIA * 16 / 9), picture())
    }

    @Test
    fun theBarUnderAClipNeitherMovesNorFadesOnAFlipToAnotherClip() = runComposeUiTest {
        val second = SeriesItem.Reel(ClipPost("second", Clip(posted_at = java.time.Instant.EPOCH)), "second.mp4")
        place.lift = ListLift(lift = 0f, photoLimit = 500f)
        open(squareHashedClip(), second, decoder = TallStill())
        assertEquals("clip", place.viewer?.shown?.id)
        fun meter() = onNodeWithTag(VIEWER_METER)
        fun drawn(): Float = meter().captureToImage().toPixelMap().let { map ->
            val ground = map[0, 0]
            (0 until map.width).maxOf { x -> (0 until map.height).maxOf { y -> oklabDistance(map[x, y], ground) } }
        }
        val at = meter().fetchSemanticsNode().boundsInRoot
        val rest = drawn()
        mainClock.autoAdvance = false

        checkNotNull(place.viewer).flipTo(1)
        val frames = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            assertEquals(at, meter().fetchSemanticsNode().boundsInRoot)
            drawn()
        }

        assertTrue(frames.all { abs(it - rest) < 1f }, "the meter faded from $rest: $frames")
    }

    @Test
    fun theButtonsTheAgeAndThePauseGlyphOfAClipStandStill() = runComposeUiTest {
        val older = SeriesItem.Reel(ClipPost("older", Clip(posted_at = java.time.Instant.EPOCH.minusSeconds(7200))), "older.mp4")
        place.lift = ListLift(lift = 0f, photoLimit = 500f)
        open(squareHashedClip(), older, decoder = TallStill(audible = true))
        fun placed(node: SemanticsNode) = Rect(node.positionInRoot, node.size.toSize())
        fun at(node: SemanticsNodeInteraction) = placed(node.fetchSemanticsNode())
        fun buttons() = listOf(onNodeWithTag(VIEWER_CLOSE), onNodeWithTag(VIEWER_SHARE), onNode(isToggleable()), onNodeWithTag(VIEWER_METER)).map(::at)
        fun assertAgeAboveTheWave() = assertEquals(at(onNodeWithTag(MEDIA_ZOOM_TAG)).left + 14f, at(onNodeWithTag(POST_RING_AGE)).left, 3f)
        val rest = buttons()
        var glyphs = 0
        assertAgeAboveTheWave()
        mainClock.autoAdvance = false
        fun watch() = repeat(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            assertEquals(rest, buttons())
            onAllNodesWithTag(CLIP_GLYPH_TAG).fetchSemanticsNodes().forEach {
                glyphs++
                assertTrue((placed(it).center - photo().center).getDistance() <= 1f, "the glyph at ${placed(it)} left the centre of ${photo()}")
            }
        }

        onNodeWithTag(CARD_MEDIA_PHOTO).performClick()
        watch()
        onNodeWithTag(VIEWER_CLOSE).performMouseInput { moveTo(center) }
        watch()
        onNodeWithTag(CARD_MEDIA_PHOTO).performClick()
        watch()
        checkNotNull(place.viewer).flipTo(1)
        watch()

        assertTrue(glyphs > 0, "the pause glyph was never seen")
        assertAgeAboveTheWave()
    }

    @Test
    fun theControlsOfANarrowPostStandOnThePictureNotOnTheCardBesideIt() = runComposeUiTest {
        place.lift = ListLift(lift = 0f, photoLimit = 300f)
        open(SeriesItem.Shot("narrow", Photo(width = 400, height = 800, posted_at = java.time.Instant.EPOCH), "narrow.jpg"))
        val frame = photo()
        val half = frame.height / 4
        val picture = Rect(frame.center.x - half, frame.top, frame.center.x + half, frame.bottom)
        fun placed(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }

        assertTrue(picture.width < frame.width / 2, "$picture in $frame")
        assertEquals(picture.topRight + Offset(-15f, 15f), placed(VIEWER_CLOSE).center)
        assertEquals(picture.left + 6f, placed(POST_RING_AGE).left, 1f)
    }

    @Test
    fun aPanelLeavingTheCardClosesTheViewer() = runComposeUiTest {
        open(wide)

        panelComposed = false
        waitForIdle()

        assertNull(place.viewer)
    }

    @Test
    fun aButtonOnThePhotoLightsItsGlyphOnHoverAndDrawsNoCircle() = runComposeUiTest {
        open(shot("tall", 400, 800), decoder = TallStill())
        val button = onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode().boundsInRoot
        fun pixels() = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        fun brightest(map: PixelMap) = (-6..6).maxOf { x -> (-6..6).maxOf { map[button.center.x.toInt() + x, button.center.y.toInt() + it].luminance() } }
        val beside = IntOffset(button.center.x.toInt() - 13, button.center.y.toInt())
        val rest = pixels()

        onNodeWithTag(VIEWER_CLOSE).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(FRAME * SLIDE_FRAMES)
        val hovered = pixels()

        assertEquals(rest[beside.x, beside.y], hovered[beside.x, beside.y])
        assertTrue(brightest(hovered) > brightest(rest), "${brightest(rest)} to ${brightest(hovered)}")
    }

    private fun shot(id: String, width: Int, height: Int) = SeriesItem.Shot(id, Photo(width = width, height = height), "$id.jpg")

    private class TallStill(private val audible: Boolean = false) : ClipDecoder {
        override fun firstFrame(file: String): ImageBitmap = tallFrame()

        override fun hasSound(file: String): Boolean = audible

        override suspend fun play(
            file: String,
            sound: Boolean,
            limit: Duration?,
            pausedAt: StateFlow<Duration?>,
            show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
        ) = awaitCancellation()
    }

    private fun squareHashedClip(): SeriesItem {
        val hash = argbToThumbHash(32, 32, IntArray(32 * 32) { 0xFF808080.toInt() }).toByteString()
        return SeriesItem.Reel(ClipPost("clip", Clip(posted_at = java.time.Instant.EPOCH, thumbhash = hash)), "clip.mp4")
    }

    private fun decodedTallStill() = ClipStills().apply { frames.put("clip:clip.mp4", Int.MAX_VALUE, tallFrame()) }

    private fun ComposeUiTest.open(
        vararg posts: SeriesItem,
        own: OwnPostActions? = null,
        share: (SeriesItem) -> Unit = {},
        decoder: ClipDecoder? = null,
        stills: ClipStills = ClipStills(),
    ) {
        setContent {
            val series = remember(gone) { TileSeries(posts.filter { it.id != gone }, emptySet(), onShare = share, ownActions = own, place = place) }
            val ambient = remember { CardAmbient(decoder, stills) }
            CompositionLocalProvider(LocalNow provides mutableStateOf(Instant.fromEpochSeconds(0)), *LocalCardAmbient providesWithMedia ambient) {
                MaterialTheme {
                    MediaScreenLayout(Modifier.size(1000.dp, 1200.dp).testTag(SCREEN)) {
                        screen = LocalMediaScreen.current
                        viewing = if (asked) rememberMediaViewing(series, posts[0].id, DpSize(PILL.dp, PILL.dp), onDismiss = { asked = false }) else null
                        viewing?.Registers()
                        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                        DisposableEffect(dispatcher) {
                            dispatcher.addInput(back)
                            onDispose { dispatcher.removeInput(back) }
                        }
                        val list = rememberScrollableState { it.also { by -> listScrolled += by } }
                        Box(Modifier.fillMaxSize().scrollable(list, Orientation.Vertical)) {
                            Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).width(WIDTH.dp).holdsCardMedia(place)) {
                                Box(Modifier.size(PILL.dp).cardMediaFace(viewing, posts.first().id)) { viewing?.run { ThumbPicture(current.id) } }
                                if (panelComposed) CardMediaPanel(place)
                            }
                            Box(Modifier.offset(x = NEIGHBOUR_LEFT.dp).size(PILL.dp).testTag(NEIGHBOUR).clickable { neighbourClicks++ })
                            otherTile?.let {
                                Box(Modifier.offset(NEIGHBOUR_LEFT.dp, OTHER_TILE_TOP.dp).size(PILL.dp)) { MediaStage(it, fullscreen = false) }
                            }
                        }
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
        assertEquals(Rect(INSET.toFloat(), PILL.toFloat(), WIDTH - INSET.toFloat(), PILL + MEDIA / 2f), photo())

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
    fun theEdgeShadesDoNotDarkenTheCardAroundAFlyingPhoto() = runComposeUiTest {
        asked = false
        open(wide)
        val corner = IntOffset(WIDTH - INSET - 3, PILL + MEDIA / 2 - 12)
        fun pixel() = onNodeWithTag(SCREEN).captureToImage().toPixelMap()[corner.x, corner.y]
        val card = pixel()
        mainClock.autoAdvance = false
        var seen = 0
        fun watch() = repeat(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            val drawn = pixel()
            val flown = checkNotNull(screen).drawnFlight ?: return@repeat

            if (flown.right < corner.x - 8) {
                seen++
                assertEquals(card, drawn, "the card was darkened beside the picture at $flown")
            }
        }

        asked = true
        watch()
        checkNotNull(place.viewer).showFullScreen(false)
        watch()

        assertTrue(seen > 5, "the picture stood short of the corner for $seen frames")
    }

    @Test
    fun aTallPhotoStandsWholeInTheSpaceTheListLeaves() = runComposeUiTest {
        place.lift = ListLift(lift = 0f, photoLimit = 300f)
        open(tall)
        assertEquals(300f - INSET, photo().height)
        assertEquals(IntSize(144, 288), onNodeWithTag(MEDIA_ZOOM_TAG).fetchSemanticsNode().size)
    }

    @Test
    fun aTallClipWithASquareThumbhashDoesNotOpenInASquareBox() = runComposeUiTest {
        open(squareHashedClip(), decoder = TallStill(), stills = decodedTallStill())

        val shape = onNodeWithTag(CARD_MEDIA_PHOTO).fetchSemanticsNode().size.let { it.width.toFloat() / it.height }

        assertEquals(9f / 16f, shape, 0.01f)
    }

    @Test
    fun aDownloadedClipPageIsNotBlankWhileItsStillIsBeingDecoded() = runComposeUiTest {
        setContent {
            val ambient = remember { CardAmbient(null, ClipStills { awaitCancellation() }) }
            CompositionLocalProvider(*LocalCardAmbient providesWithMedia ambient) {
                Box(Modifier.size(PILL.dp).background(Color.Black).testTag(SCREEN)) {
                    SeriesStill(squareHashedClip(), cropped = false, side = PILL)
                }
            }
        }
        waitForIdle()

        val drawn = onNodeWithTag(SCREEN).captureToImage().toPixelMap()

        assertTrue(drawn[drawn.width / 2, drawn.height / 2].red > 0.3f, "${drawn[drawn.width / 2, drawn.height / 2]}")
    }

    @Test
    fun aLateClipStillEasesTheHeightAndDoesNotMoveTheList() = runComposeUiTest {
        val late = CompletableDeferred<ImageBitmap>()
        open(squareHashedClip(), decoder = TallStill(), stills = ClipStills { late.await() })
        fun lift(): ListLift {
            place.liftFor(rowTop = 300f, WIDTH.toFloat(), tileRow = 0f, Rect(0f, 0f, 1000f, 868f), Density(1f).unfoldSizes(392f))
            return checkNotNull(place.lift)
        }
        val atOpen = lift()
        val tallest = atOpen.photoLimit - INSET
        waitForIdle()
        assertEquals(MEDIA.toFloat(), photo().height)

        mainClock.autoAdvance = false
        runOnIdle { late.complete(tallFrame()) }
        val heights = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            photo().height
        }

        assertTrue(heights.last() >= tallest - 1f, "$heights")
        assertTrue(heights.zipWithNext().all { (before, after) -> after >= before }, "$heights")
        assertTrue(heights.any { it > MEDIA + 5 && it < tallest - 5 }, "the height jumped: $heights")
        assertEquals(atOpen.lift, lift().lift, "the late still moved the list")
    }

    private fun many() = Array(24) { shot("post$it", 400, 400) }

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
        assertEquals(MEDIA / 2f, photo().height)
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
        assertEquals(THUMB.toFloat(), thumb("post6").fetchSemanticsNode().boundsInRoot.width)
    }

    @Test
    fun everyNotchFlipsUnderAStillMouseLowOnATallPhotoFollowedByShorterOnes() = runComposeUiTest {
        open(tall, wide, square)
        val still = Offset(WIDTH / 2f, 600f)
        onNodeWithTag(SCREEN).performMouseInput { moveTo(still) }
        repeat(2) {
            onNodeWithTag(SCREEN).performMouseInput { scroll(1f) }
            waitForIdle()
            assertEquals(0f, listScrolled)
        }

        assertEquals(2, shown)
        assertEquals(0f, listScrolled)
    }

    @Test
    fun aFlipFromOutsideTheRowScrollsItToThePost() = runComposeUiTest {
        open(*many())

        checkNotNull(place.viewer).flipTo(7)
        waitForIdle()

        assertEquals(THUMB.toFloat(), thumb("post7").fetchSemanticsNode().boundsInRoot.width)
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

    private fun ComposeUiTest.assertWholeInTheRow(vararg ids: String) = ids.forEach {
        val cell = thumb(it).fetchSemanticsNode().boundsInRoot
        assertTrue(cell.width == THUMB.toFloat() && cell.left >= INSET && cell.right <= WIDTH - INSET, "$it at $cell")
    }

    private fun ComposeUiTest.assertCurrentClearOfTheArrows() {
        val cell = thumb("post$shown").fetchSemanticsNode().boundsInRoot
        fun arrow(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
        arrow(CARD_MEDIA_BACK)?.let { assertTrue(cell.left >= it.right, "post$shown at $cell under the back arrow $it") }
        arrow(CARD_MEDIA_AHEAD)?.let { assertTrue(cell.right <= it.left, "post$shown at $cell under the ahead arrow $it") }
    }

    @Test
    fun aClickOnAThumbnailHalfUnderAnArrowBringsItInViewWithItsNeighbour() = runComposeUiTest {
        open(*many())

        clickAt(Offset(thumb("post4").fetchSemanticsNode().boundsInRoot.left + 8f, centre("post0").y))

        assertEquals(4, shown)
        assertWholeInTheRow("post3", "post4", "post5")
        assertCurrentClearOfTheArrows()
    }

    @Test
    fun anArrowButtonBringsTheThirdThumbnailOnToTheFirstPlace() = runComposeUiTest {
        open(*many())
        fun left(id: String) = thumb(id).fetchSemanticsNode().boundsInRoot.left

        onNodeWithTag(CARD_MEDIA_AHEAD).performClick()
        waitForIdle()

        assertEquals(INSET.toFloat(), left("post3"))
    }

    @Test
    fun arrowKeysKeepTheCurrentPostBetweenTwoNeighboursMidRow() = runComposeUiTest {
        open(*many())
        repeat(5) { press(Key.DirectionRight) }
        assertEquals(5, shown)
        assertWholeInTheRow("post4", "post5", "post6")
        assertCurrentClearOfTheArrows()

        val stood = centre("post5").x
        press(Key.DirectionLeft)

        assertEquals(4, shown)
        assertEquals(stood, centre("post5").x)
    }

    @Test
    fun theCurrentThumbnailIsNeverUnderAnArrowButton() = runComposeUiTest {
        open(*many())
        for (key in List(7) { Key.DirectionRight } + List(7) { Key.DirectionLeft }) {
            press(key)
            assertCurrentClearOfTheArrows()
        }
    }

    @Test
    fun theThumbnailsStandOnTheFourColumnsOfTheTiles() = runComposeUiTest {
        open(*many())
        fun columns(vararg ids: String) = ids.map { thumb(it).fetchSemanticsNode().boundsInRoot.run { left to right } }
        val tiles = List(4) { INSET + it * (THUMB + 8f) to INSET + it * (THUMB + 8f) + THUMB }
        assertEquals(tiles, columns("post0", "post1", "post2", "post3"))

        onNodeWithTag(CARD_MEDIA_AHEAD).performClick()
        waitForIdle()

        assertEquals(tiles, columns("post3", "post4", "post5", "post6"))
    }

    @Test
    fun arrowKeysStillFlipOnceTheClickedArrowButtonIsGoneAtTheEndOfTheRow() = runComposeUiTest {
        open(*many())
        repeat(2) { clickByMouse(CARD_MEDIA_AHEAD) }
        onNodeWithTag(CARD_MEDIA_AHEAD).assertDoesNotExist()

        press(Key.DirectionRight)

        assertEquals(1, shown)
    }

    @Test
    fun aFarFlipOverTallPostsDoesNotStretchTheFrameOnTheWay() = runComposeUiTest {
        open(square, tall, tall.copy(id = "taller"), wide)
        val top = PILL + ROW_AND_GAP.toFloat()
        assertEquals(Rect(INSET.toFloat(), top, WIDTH - INSET.toFloat(), top + MEDIA), photo())

        mainClock.autoAdvance = false
        checkNotNull(place.viewer).pick(3)
        val heights = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            photo().height
        }

        assertEquals(MEDIA / 2f, heights.last(), 1f)
        assertTrue(heights.all { it <= MEDIA + 1f }, "the frame stretched on the way: $heights")
    }

    private fun ComposeUiTest.clickByMouse(tag: String) {
        onNodeWithTag(tag).performMouseInput {
            moveTo(center)
            click()
        }
        waitForIdle()
    }

    @Test
    fun theCrossStandsInTheCornerOfAnOwnPhotoAndClosesIt() = runComposeUiTest {
        open(wide, own = OwnPostActions({}))
        val cross = onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode()
        assertEquals(photo().topRight + Offset(-15f, 15f), Rect(cross.positionInRoot, cross.size.toSize()).center)

        clickByMouse(VIEWER_CLOSE)

        onNodeWithTag(CARD_MEDIA_PHOTO).assertDoesNotExist()
        assertNull(place.viewer)
    }

    @Test
    fun shareAnswersOnThePhotoWithoutClosingIt() = runComposeUiTest {
        val answer = Answer<ShareReply> { 1.seconds }
        val shared = mutableListOf<String>()
        open(
            wide,
            share = ShareAction(answer) {
                shared += it.id
                answer.show(ShareReply.COPIED)
            },
        )

        clickByMouse(VIEWER_SHARE)

        assertEquals(listOf("wide"), shared)
        onNodeWithTag(VIEWER_SHARE_ANSWER).assertExists()
        onNodeWithTag(CARD_MEDIA_PHOTO).assertExists()
    }

    @Test
    fun theCrossTakesATouchSizedClickAndTheOwnButtonsUnderThePhotoDoNot() = runComposeUiTest {
        open(wide, own = OwnPostActions({}))
        mouseTo(photo().center)

        assertEquals(IntSize(48, 48), onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode().size)
        listOf(VIEWER_SHARE, VIEWER_DELETE).forEach {
            val size = onNodeWithTag(it).fetchSemanticsNode().size
            assertEquals(IntSize(40, 40), size, it)
        }
    }

    @Test
    fun aFriendsPostHasNoDelete() = runComposeUiTest {
        open(wide)
        mouseTo(photo().center)

        onNodeWithTag(VIEWER_DELETE).assertDoesNotExist()
    }

    @Test
    fun anOwnPostIsDeletedInTwoClicksFromThePhoto() = runComposeUiTest {
        val done = mutableListOf<String>()
        open(wide, own = OwnPostActions({ done += "delete ${it.id}" }))

        clickByMouse(VIEWER_DELETE)
        assertEquals(emptyList(), done)
        clickByMouse(VIEWER_DELETE)

        assertEquals(listOf("delete wide"), done)
        onNodeWithTag(CARD_MEDIA_PHOTO).assertExists()
    }

    @Test
    fun theButtonsOfAnOwnPostStandUnderThePhotoAndUnderTheSeekBarOfAClip() = runComposeUiTest {
        open(wide, SeriesItem.Reel(ClipPost("clip", Clip(posted_at = java.time.Instant.EPOCH)), "clip.mp4"), own = OwnPostActions({}))
        fun bounds(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val own = listOf(VIEWER_DELETE, VIEWER_SHARE)
        own.forEach { assertTrue(bounds(it).top >= photo().bottom, "$it at ${bounds(it)} covers ${photo()}") }

        checkNotNull(place.viewer).flipTo(1)
        waitForIdle()

        own.forEach { assertTrue(bounds(it).top >= bounds(VIEWER_METER).bottom, "$it at ${bounds(it)} covers ${bounds(VIEWER_METER)}") }
    }

    @Test
    fun aPostThatIsNotDownloadedSaysSoAndCannotBeShared() = runComposeUiTest {
        open(wide.copy(file = null))

        onNodeWithTag(NOT_DOWNLOADED_TAG).assertExists()
        onNodeWithTag(VIEWER_SHARE).assertIsNotEnabled()
    }

    @Test
    fun aClipHasItsAgeShareAndMeterOnThePicture() = runComposeUiTest {
        open(SeriesItem.Reel(ClipPost("clip", Clip(posted_at = java.time.Instant.EPOCH)), "clip.mp4"))
        val age = onNodeWithTag(POST_RING_AGE).fetchSemanticsNode().boundsInRoot
        val meter = onNodeWithTag(VIEWER_METER).fetchSemanticsNode().boundsInRoot
        val share = onNodeWithTag(VIEWER_SHARE).fetchSemanticsNode().boundsInRoot

        assertTrue(photo().contains(age.center) && age.top > photo().center.y, "$age ${photo()}")
        assertTrue(photo().contains(share.center) && share.bottom < photo().center.y, "$share ${photo()}")
        assertTrue(photo().contains(meter.center), "$meter ${photo()}")
        assertEquals(photo().bottom - 2f, meter.bottom, 1f)
        assertTrue(age.bottom <= meter.center.y, "$age on the wave of $meter")
    }

    @Test
    fun theAgeGlidesDownFromAboveTheWaveWhenAClipFlipsToAPhoto() = runComposeUiTest {
        val dated = SeriesItem.Shot("dated", Photo(width = 400, height = 400, posted_at = java.time.Instant.EPOCH), "dated.jpg")
        open(squareHashedClip(), dated, decoder = TallStill())
        fun lifts() = onAllNodesWithTag(POST_RING_AGE).fetchSemanticsNodes().map { photo().bottom - it.boundsInRoot.bottom }
        val onClip = lifts().single()
        mainClock.autoAdvance = false

        checkNotNull(place.viewer).flipTo(1)
        val frames = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            onAllNodesWithTag(VIEWER_WAVE, useUnmergedTree = true).fetchSemanticsNodes().forEach { wave ->
                val age = onAllNodesWithTag(POST_RING_AGE).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
                val top = wave.positionInRoot.y
                assertTrue(age <= top + wave.size.height / 2f, "the age at $age crosses the wave from $top")
            }
            lifts().max()
        }

        assertEquals(onClip - 18f, frames.last(), 1f)
        assertNoJump(listOf(onClip) + frames, 18f)
    }

    @Test
    fun theMeterAndGlyphOfAClipFlippedAwayFromDoNotVanishInOneFrame() = runComposeUiTest {
        open(squareHashedClip(), square, decoder = TallStill())
        onNodeWithTag(CARD_MEDIA_PHOTO).performClick()
        waitForIdle()
        onNodeWithTag(CLIP_GLYPH_TAG).assertExists()
        mainClock.autoAdvance = false

        checkNotNull(place.viewer).flipTo(1)
        repeat(2) { mainClock.advanceTimeByFrame() }
        onNodeWithTag(VIEWER_METER).assertExists()
        onNodeWithTag(CLIP_GLYPH_TAG).assertExists()

        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithTag(VIEWER_METER).assertDoesNotExist()
        onNodeWithTag(CLIP_GLYPH_TAG).assertDoesNotExist()
    }

    @Test
    fun theCookieDoesNotSnapOntoItsThumbnailAtTheEndOfARoll() = runComposeUiTest {
        open(*many())
        val from = centre("post0")
        val to = centre("post1")
        mainClock.autoAdvance = false

        checkNotNull(place.viewer).flipTo(1)
        val rolled = List(SLIDE_FRAMES) {
            mainClock.advanceTimeByFrame()
            onNodeWithTag(CARD_MEDIA_COOKIE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        }

        val cell = to.x - from.x
        val widest = (listOf(from.x) + rolled).zipWithNext { one, next -> next - one }.max()
        assertTrue(widest < cell / 4, "the cookie took $widest of a $cell cell in one frame: $rolled")
        assertEquals(to.x, rolled.last(), 1f)
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun theCookieStandsOnTheCurrentThumbnailAndRollsAfterTheMouse() = runComposeUiTest {
        open(*many())
        fun cookie() = onNodeWithTag(CARD_MEDIA_COOKIE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        fun under(at: Int) = thumb("post$at").fetchSemanticsNode().boundsInRoot
        assertEquals(under(0).center.x, cookie().x, 1f)

        val halfWay = (under(0).center + under(1).center) / 2f
        mouseTo(halfWay)

        assertEquals(halfWay.x, cookie().x, 1f)
    }

    @Test
    fun noFrameOfAFlipToOrFromAClipIsBlank() = runComposeUiTest {
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(PlatformContext.INSTANCE)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .build(),
        )
        try {
            val stills = ClipStills()
            fun clip(id: String, color: Color): SeriesItem {
                stills.frames.put("$id:$id.mp4", Int.MAX_VALUE, filled(color))
                return SeriesItem.Reel(ClipPost(id, Clip(posted_at = java.time.Instant.EPOCH)), "$id.mp4")
            }
            val photo = File.createTempFile("red", ".png").apply { deleteOnExit() }
            photo.writeBytes(Image.makeFromBitmap(filled(Color.Red).asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            open(
                SeriesItem.Shot("red", Photo(width = SIDE, height = SIDE), photo.path),
                clip("green", Color.Green),
                clip("blue", Color.Blue),
                decoder = TallStill(),
                stills = stills,
            )
            // Every picture is a pure primary, so any mix of them sums to one channel; the ground and black do not.
            fun sample(): List<Color> = onNodeWithTag(CARD_MEDIA_PHOTO).captureToImage().toPixelMap().let { map ->
                listOf(0.3f to 0.3f, 0.5f to 0.5f, 0.7f to 0.7f).map { (x, y) -> map[(map.width * x).toInt(), (map.height * y).toInt()] }
            }
            fun assertShows(color: Color) = assertTrue(sample().all { oklabDistance(it, color) < 1f }, "not $color: ${sample()}")
            assertShows(Color.Red)

            for ((page, color) in listOf(1 to Color.Green, 2 to Color.Blue, 0 to Color.Red)) {
                mainClock.autoAdvance = false
                checkNotNull(place.viewer).flipTo(page)
                var mixed = 0
                repeat(SLIDE_FRAMES) { frame ->
                    mainClock.advanceTimeBy(FRAME)
                    val seen = sample()
                    assertTrue(seen.all { abs((it.red + it.green + it.blue) * it.alpha - 1f) < BLEND_ERROR }, "blank at frame $frame to $page: $seen")
                    if (seen.distinct().size > 1) mixed++
                }
                mainClock.autoAdvance = true
                waitForIdle()
                assertTrue(mixed > 0, "the two pictures were never seen side by side on the way to $page")
                assertShows(color)
            }
        } finally {
            SingletonImageLoader.reset()
        }
    }

    private fun filled(color: Color) = ImageBitmap(SIDE, SIDE).also {
        Canvas(it).drawRect(0f, 0f, SIDE.toFloat(), SIDE.toFloat(), Paint().apply { this.color = color })
    }
}
