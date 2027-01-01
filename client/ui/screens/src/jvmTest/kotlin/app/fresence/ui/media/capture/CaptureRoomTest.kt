package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.Heard
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.scaledDown
import app.fresence.uikit.captureToImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.BufferedSource
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private const val PREVIEW = "preview"
private const val SHOT_FRAMES = 12
private const val LIT = 0.9f
private const val MID_MOTION_MS = 50L
private const val NOTICE_SETTLED_MS = 1000L
private const val SAME_PICTURE = 0.05f
private const val SEEN_ON_PAGE = 0.5f
private const val STRIPED_SIDE = 1024
private const val STRIPE = 8
private const val SLOW_DECODE_MS = 300L
private const val STUCK_DECODE_MS = 3000L
private val Phone = Size(390f, 844f)

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class CaptureRoomTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val agent = SampleAgent(clock, readFile = { File(it).takeIf(File::exists)?.readBytes() })
    private val state = AppState(agent, "0.30.1", actions) {}
    private val shared = mutableListOf<Pair<String, String>>()
    private val session = FakeClipSession().apply {
        records = false
        viewfinder = { Box(it.testTag(PREVIEW)) }
    }
    private val back = TestBack()
    private var decoding = CompletableDeferred(Unit)

    private val covers = mutableListOf<Int>()

    private val platform = object : BarePlatform() {
        override val photoSources = object : PhotoSources by PhotoSources.None {
            override suspend fun decode(source: BufferedSource): ImageBitmap {
                decoding.await()
                return source.readByteArray().decodeToImageBitmap()
            }

            override suspend fun decode(source: BufferedSource, cover: Int): ImageBitmap {
                covers += cover
                return decode(source).let { it.scaledDown(cover.toFloat() / minOf(it.width, it.height)) }
            }
        }

        override val mediaShare = object : MediaShare {
            override suspend fun share(file: String, mime: String): MediaShared {
                shared += file to mime
                return MediaShared.SENT
            }
        }

        override val clipRecorder = object : ClipRecorder {
            override val permitted = true

            override suspend fun requestPermissions() = true

            @Composable
            override fun rememberSession(): ClipSession = session
        }
    }

    private fun ComposeUiTest.room(theme: SystemTheme = SystemTheme.Unknown) {
        setContent {
            CompositionLocalProvider(LocalSystemTheme provides theme) {
                Heard(back)
                TestShell(state, platform, actions, computer = false, clock = clock)
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.tapRoomButton() =
        onNode(hasContentDescription("Camera") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()

    private fun ComposeUiTest.previewWidth() = onNodeWithTag(PREVIEW, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width

    private fun ComposeUiTest.cameraOnScreen() = onAllNodesWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.midMotion() {
        mainClock.advanceTimeBy(MID_MOTION_MS)
    }

    @Test
    fun theCameraGrowsFromTheRoomButton() = runSkikoOnMainClock {
        room()
        mainClock.autoAdvance = false
        tapRoomButton()
        midMotion()
        val opening = previewWidth()
        mainClock.autoAdvance = true
        waitForIdle()

        assertTrue(opening < previewWidth())
    }

    @Test
    fun aClosedCameraShrinksBackAndLeavesTheScreen() = runSkikoOnMainClock {
        room()
        tapRoomButton()
        waitForIdle()
        val full = previewWidth()
        mainClock.autoAdvance = false
        back.back()
        midMotion()
        assertTrue(previewWidth() < full)
        mainClock.autoAdvance = true
        waitForIdle()

        assertTrue(!cameraOnScreen())
    }

    @Test
    fun aCameraReopenedWhileItClosesStillTakesAPhoto() = reopenedWhileItCloses(size = null)

    @Test
    fun aPhoneCameraWhosePreviewTakesTouchesIsReopenedWhileItCloses() {
        session.viewfinder = { Box(it.testTag(PREVIEW).pointerInput(Unit) {}) }
        reopenedWhileItCloses(Phone)
    }

    private fun reopenedWhileItCloses(size: Size?) = runSkikoOnMainClock(size) {
        room()
        tapRoomButton()
        waitForIdle()
        mainClock.autoAdvance = false
        back.back()
        midMotion()
        tapRoomButton()
        mainClock.autoAdvance = true
        waitForIdle()

        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
        waitForIdle()

        assertEquals(1, session.photographed)
    }

    private fun ComposeUiTest.screen() = onRoot().captureToImage().toPixelMap()

    private fun ComposeUiTest.shutterTappedWith(written: CompletableDeferred<Unit>) {
        session.viewfinder = { Box(it.background(Color.White).testTag(PREVIEW)) }
        session.onShoot = { written.await() }
        room()
        tapRoomButton()
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
    }

    private fun ComposeUiTest.viewfinderLight(): List<Float> {
        val centre = onNodeWithTag(PREVIEW, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        return List(SHOT_FRAMES) {
            mainClock.advanceTimeByFrame()
            screen()[centre.x.toInt(), centre.y.toInt()].green
        }
    }

    @Test
    fun aPhotoThatFailsBeforeTheCameraHasAFrameNeverDarkensTheViewfinder() = runSkikoOnMainClock(Phone) {
        val written = CompletableDeferred<Unit>()
        session.photographs = false
        shutterTappedWith(written)
        val whileTaken = viewfinderLight()
        written.complete(Unit)
        val afterwards = viewfinderLight()

        assertEquals(emptyList(), (whileTaken + afterwards).filter { it < LIT }, "$whileTaken then $afterwards")
    }

    @Test
    fun aPhotoOfALiveViewfinderDarkensItAtTheTapBeforeItsFileIsWritten() = runSkikoOnMainClock(Phone) {
        session.shown = solid(Color.Red)
        shutterTappedWith(CompletableDeferred())
        val light = viewfinderLight()

        assertTrue(light.any { it < LIT }, "the shot waited for its file: $light")
    }

    @Test
    fun aShotTappedBeforeTheCameraHasAFrameShowsNoEmptyTile() = runSkikoOnMainClock(Phone) {
        val written = CompletableDeferred<Unit>()
        val firstFrame = CompletableDeferred<Unit>()
        session.onFirstFrame = {
            firstFrame.await()
            session.shown = solid(Color.Red)
        }
        shutterTappedWith(written)
        val before = screen()
        viewfinderLight()
        val waiting = screen()
        firstFrame.complete(Unit)
        written.complete(Unit)
        val light = viewfinderLight()
        val tile = onNodeWithTag(CAPTURE_SHOT_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val (x, y) = tile.center.x.toInt() to tile.center.y.toInt()

        assertEquals(before[x, y], waiting[x, y], "a tile without a picture was shown")
        assertNotEquals(before[x, y], screen()[x, y], "the taken photo did not reach its tile")
        assertTrue(light.any { it < LIT }, "a taken photo did not darken the viewfinder: $light")
    }

    @Test
    fun aShotNotPostedYetCanBeShared() = runSkikoOnMainClock {
        agent.uploadsHeld = true
        room()
        tapRoomButton()
        waitForIdle()
        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
        waitForIdle()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()

        onNodeWithTag(CAPTURE_RIGHT_TAG, useUnmergedTree = true).performClick()
        waitForIdle()

        assertEquals(listOf("still.jpg" to "image/jpeg"), shared)
    }

    private fun solid(color: Color) = ImageBitmap(8, 8).also { Canvas(it).drawRect(Rect(0f, 0f, 8f, 8f), Paint().apply { this.color = color }) }

    private fun solidFile(color: Color): String {
        val file = File.createTempFile("shot", ".png").apply { deleteOnExit() }
        val pixels = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until 8) for (y in 0 until 8) pixels.setRGB(x, y, color.toArgb())
        ImageIO.write(pixels, "png", file)
        return file.path
    }

    private fun postedCount() = agent.model.value.media.items.values.flatten().distinctBy { it.ref.id }.size

    private fun ComposeUiTest.openTheShot() {
        room()
        tapRoomButton()
        waitForIdle()
        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
        waitForIdle()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.colorAtTheShotCentre(): Color {
        val shot = onNodeWithTag(CAPTURE_SHOT_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        return onRoot().captureToImage().toPixelMap()[shot.x.toInt(), shot.y.toInt()]
    }

    @Test
    fun aFinishedPictureReplacesTheFrameTheShotWasCoveredWith() = runSkikoOnMainClock {
        agent.uploadsHeld = true
        session.shown = solid(Color.Green)
        session.photoFile = solidFile(Color.Blue)
        openTheShot()

        waitUntil { colorAtTheShotCentre().run { blue > green } }
    }

    @Test
    fun aSentClipKeepsItsFrameInsteadOfABlurOnceItIsPosted() = runSkikoOnMainClock {
        val before = postedCount()
        room()
        sendAClip()

        assertEquals(before + 1, postedCount())
        assertEquals(Color.Green, colorAtTheShotCentre())
    }

    @Test
    fun aClipPostedAfterTheCameraWasReopenedKeepsItsFrame() = runSkikoOnMainClock {
        agent.uploadsHeld = true
        val before = postedCount()
        room()
        sendAClip()
        back.back()
        mainClock.advanceTimeBy(NOTICE_SETTLED_MS)
        assertTrue(!cameraOnScreen())
        tapRoomButton()
        mainClock.advanceTimeBy(NOTICE_SETTLED_MS)
        agent.uploadsHeld = false
        mainClock.advanceTimeBy(NOTICE_SETTLED_MS)

        assertEquals(before + 1, postedCount())
        assertEquals(Color.Green, colorAtTheShotCentre())
    }

    private fun ComposeUiTest.sendAClip() {
        session.records = true
        session.takeLength = 3.seconds
        session.shown = solid(Color.Green)
        tapRoomButton()
        waitForIdle()
        onNodeWithText("Video").performClick()
        waitForIdle()
        // A running recording never goes idle.
        mainClock.autoAdvance = false
        repeat(2) {
            onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(NOTICE_SETTLED_MS)
        }
    }

    @Test
    fun anOpenedShotIsShownOverTheLivePreview() = runSkikoOnMainClock {
        agent.uploadsHeld = true
        session.viewfinder = { Box(it.background(Color.Red).testTag(PREVIEW)) }
        session.shown = solid(Color.Green)
        openTheShot()

        waitUntil { colorAtTheShotCentre().run { green > red } }
    }

    private fun ComposeUiTest.slotColors(): List<Color> {
        val pixels = onRoot().captureToImage().toPixelMap()
        return onAllNodes(hasContentDescription("Photo")).fetchSemanticsNodes()
            .map { it.boundsInRoot.center }
            .filter { it.x < pixels.width }
            .map { pixels[it.x.toInt(), it.y.toInt()] }
    }

    @Test
    fun theChosenThumbnailBeingSentHasOneOutline() = runSkikoOnMainClock(Phone) {
        agent.uploadsHeld = true
        session.shown = solid(Color.Green)
        room()
        tapRoomButton()
        waitForIdle()
        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
        waitForIdle()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()

        val cell = onAllNodes(hasContentDescription("Photo"))[0].fetchSemanticsNode().boundsInRoot
        val besideTheRing = onRoot().captureToImage().toPixelMap()[(cell.left + 1.5f * density.density).toInt(), cell.center.y.toInt()]

        assertTrue(besideTheRing.green > besideTheRing.red, "the selection edge is drawn around the ring: $besideTheRing")
    }

    @Test
    fun theChosenThumbnailsRingIsSeenAroundAWhitePictureOnALightPage() = ringOnALightPage(Color.White)

    @Test
    fun theChosenThumbnailsRingIsSeenAroundABlackPictureOnALightPage() = ringOnALightPage(Color.Black)

    @Test
    fun aDarkPageDrawsNoLineBetweenTheRingAndThePicture() = chosenThumbnail(Color.Red, SystemTheme.Dark) { across ->
        val ring = across(1.5f)
        val insideTheRing = across(4f)
        val furtherIn = across(8f)

        assertTrue(ring.luminance() > LIT, "the ring is not the on-camera white: $ring")
        assertTrue(abs(insideTheRing.luminance() - furtherIn.luminance()) < SAME_PICTURE, "a line $insideTheRing on the picture $furtherIn")
    }

    private fun ringOnALightPage(picture: Color) = chosenThumbnail(picture, SystemTheme.Light) { across ->
        val page = across(-2f)
        val ring = across(1.5f)
        val insideTheRing = across(4f)

        assertTrue(page.luminance() - ring.luminance() > SEEN_ON_PAGE, "the ring $ring is lost on the page $page")
        assertTrue(insideTheRing.luminance() - ring.luminance() > SEEN_ON_PAGE, "the ring $ring is lost on the picture $insideTheRing")
    }

    private fun chosenThumbnail(picture: Color, theme: SystemTheme, check: ((Float) -> Color) -> Unit) = runSkikoOnMainClock(Phone) {
        runBlocking { agent.post(LocalFile(solidFile(picture)), MediaKind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false) }
        room(theme)
        tapRoomButton()
        waitForIdle()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()

        val cell = onNode(hasContentDescription("Photo") and isSelected()).fetchSemanticsNode().boundsInRoot
        val pixels = onRoot().captureToImage().toPixelMap()
        check { x -> pixels[(cell.left + x * density.density).toInt(), cell.center.y.toInt()] }
    }

    private fun stripedFile(): String {
        val file = File.createTempFile("stripes", ".png").apply { deleteOnExit() }
        val pixels = BufferedImage(STRIPED_SIDE, STRIPED_SIDE, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until STRIPED_SIDE) {
            val stripe = if (x / STRIPE % 2 == 0) Color.Black else Color.White
            for (y in 0 until STRIPED_SIDE) pixels.setRGB(x, y, stripe.toArgb())
        }
        ImageIO.write(pixels, "png", file)
        return file.path
    }

    // A run across the middle of the big picture: one colour, the grey of a small copy, or black and white stripes.
    private fun ComposeUiTest.acrossThePicture(centre: Offset): List<Color> {
        val pixels = onRoot().captureToImage().toPixelMap()
        return (-STRIPE * 2..STRIPE * 2).map { pixels[centre.x.toInt() + it, centre.y.toInt()] }
    }

    private fun Color.isRed() = red > LIT && green < SAME_PICTURE

    private fun ownPostsNewestFirst() = agent.model.value.media.items.values.flatten().filter { it.owner == agent.model.value.me?.account }
        .sortedByDescending { it.postedAt }.map { it.ref.id }.distinct()

    // The newest post, a red one, is open; the oldest, striped, was only decoded for its cell: the next one is already built under it.
    private fun ComposeUiTest.redOpenOverStriped(): Offset {
        runBlocking {
            val mine = agent.model.value.media.items.values.flatten().filter { it.owner == agent.model.value.me?.account }
            mine.distinctBy { it.ref.id }.forEach { agent.deleteMedia(it.ref.id) }
            listOf(stripedFile(), solidFile(Color.Green), solidFile(Color.Red)).forEach {
                agent.post(LocalFile(it), MediaKind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false)
                clock.advance(1.seconds)
            }
        }
        room()
        tapRoomButton()
        waitForIdle()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()
        decoding = CompletableDeferred()
        val centre = onNodeWithTag(CAPTURE_SHOT_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        assertTrue(acrossThePicture(centre).all { it.isRed() }, "the red post is not the open one: ${acrossThePicture(centre)}")
        return centre
    }

    private fun ComposeUiTest.assertRedStaysUntilStripesAreSharp(centre: Offset) {
        mainClock.advanceTimeBy(SLOW_DECODE_MS)
        val held = acrossThePicture(centre)
        assertTrue(held.all { it.isRed() }, "the red picture gave way before the next was decoded: $held")

        decoding.complete(Unit)
        mainClock.autoAdvance = true
        waitForIdle()

        val shown = acrossThePicture(centre)
        val contrast = shown.maxOf { it.luminance() } - shown.minOf { it.luminance() }
        assertTrue(contrast > LIT, "the striped picture is soft: $shown")
    }

    @Test
    fun aPostChosenAmongYourPostsIsNeverDrawnSoftAndThenSharp() = runSkikoOnMainClock(Phone) {
        val centre = redOpenOverStriped()

        mainClock.autoAdvance = false
        onAllNodes(hasContentDescription("Photo"))[2].performClick()

        assertRedStaysUntilStripesAreSharp(centre)
    }

    @Test
    fun aDeletedPostStaysUntilTheNextOneIsSharp() = runSkikoOnMainClock(Phone) {
        val centre = redOpenOverStriped()
        decoding.complete(Unit)
        runBlocking { agent.deleteMedia(ownPostsNewestFirst()[1]) }
        waitForIdle()
        decoding = CompletableDeferred()

        mainClock.autoAdvance = false
        runBlocking { agent.deleteMedia(ownPostsNewestFirst()[0]) }

        assertRedStaysUntilStripesAreSharp(centre)
    }

    @Test
    fun aPictureSlowToDecodeDoesNotKeepThePreviousOneOnScreen() = runSkikoOnMainClock(Phone) {
        val centre = redOpenOverStriped()

        onAllNodes(hasContentDescription("Photo"))[2].performClick()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(STUCK_DECODE_MS)

        val shown = acrossThePicture(centre)
        assertTrue(shown.none { it.isRed() }, "the red picture is still shown: $shown")
    }

    private fun ComposeUiTest.trashTappedTwice() = repeat(2) {
        onNodeWithTag(CAPTURE_LEFT_TAG, useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(MID_MOTION_MS)
    }

    private fun postedPerRoom() = agent.model.value.media.items.values.sumOf { it.size }

    @Test
    fun neitherTheTrashNorARoomActsOnAPostThatIsNotOnScreenYet() = runSkikoOnMainClock(Phone) {
        redOpenOverStriped()
        val posted = postedCount()
        val inRooms = postedPerRoom()

        mainClock.autoAdvance = false
        onAllNodes(hasContentDescription("Photo"))[2].performClick()
        mainClock.advanceTimeBy(MID_MOTION_MS)
        trashTappedTwice()
        onNodeWithText("Weekend").performClick()
        mainClock.advanceTimeBy(MID_MOTION_MS)

        assertEquals(posted, postedCount(), "a post still waiting to be shown was deleted")
        assertEquals(inRooms, postedPerRoom(), "a post still waiting to be shown changed rooms")

        decoding.complete(Unit)
        mainClock.advanceTimeBy(MID_MOTION_MS)
        trashTappedTwice()

        assertEquals(posted, postedCount(), "a post still fading in was deleted")

        mainClock.autoAdvance = true
        waitForIdle()
        mainClock.autoAdvance = false
        trashTappedTwice()

        assertEquals(posted - 1, postedCount(), "the post on screen was not deleted")
    }

    @Test
    fun thePostsPageDecodesNoPictureAtItsCameraSize() = runSkikoOnMainClock(Phone) {
        runBlocking {
            listOf(Color.Red, Color.Green, Color.Blue).forEach {
                agent.post(LocalFile(solidFile(it)), MediaKind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false)
            }
        }
        room()
        tapRoomButton()
        waitForIdle()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()

        assertTrue(covers.isNotEmpty() && covers.all { it in 1..Phone.width.toInt() }, "$covers")
        assertTrue(covers.any { it < Phone.width / 3 }, "a grid cell asks for a cell's worth: $covers")
    }

    @Test
    fun thePostsPageOpenedAgainShowsEachSlotsOwnPictureAtOnce() = runSkikoOnMainClock(Phone) {
        runBlocking {
            listOf(Color.Red, Color.Green, Color.Blue, Color.Yellow, Color.Cyan, Color.Magenta).forEach {
                agent.post(LocalFile(solidFile(it)), MediaKind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false)
            }
        }
        room()
        tapRoomButton()
        waitForIdle()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()
        val first = slotColors()
        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
        waitForIdle()

        decoding = CompletableDeferred()
        onNode(hasContentDescription("Your posts")).performClick()
        waitForIdle()

        val again = slotColors()
        assertEquals(first.size, again.size)
        first.zip(again).forEachIndexed { slot, (was, shown) ->
            // A kept preview is smaller than the picture it stands for.
            val off = maxOf(abs(was.red - shown.red), abs(was.green - shown.green), abs(was.blue - shown.blue))
            assertTrue(off < SAME_PICTURE, "slot $slot reopened as $shown, its picture is $was")
        }
    }
}
