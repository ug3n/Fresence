package app.fresence.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.MediaId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Look
import app.fresence.ui.onboarding.sample.measure
import app.fresence.ui.onboarding.sample.photosTile
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.uikit.captureToImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.media.v1.Kind
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class EditorMediaPreviewTest : MainClockTest() {
    @BeforeTest
    fun loadPicturesInTheFrameThatAsks() {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
    }

    @AfterTest
    fun dropTheImageLoader() = SingletonImageLoader.reset()

    @Test
    fun theEditorGridMediaTileShowsTheSampleTrack() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        showCardEditor(SampleAgent(DemoClock()))
        onNodeWithText("Last Tram Aquarium").assertExists()
    }

    @Test
    fun aPostNobodyFetchedYetLoadsInTheEditor() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        showCardEditor(agent)
        waitUntil { agent.model.value.media.files.isNotEmpty() }
        mainClock.advanceTimeBy(HOVER_MS)
        onNodeWithText("No photo").assertDoesNotExist()
        onNodeWithContentDescription("Loading").assertDoesNotExist()
    }

    @Test
    fun aPostThatCouldNotLoadShowsTheRetryMarkInTheEditor() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        val clock = DemoClock()
        val base = sampleModel(clock.now())
        val sample = SampleAgent(clock, base.copy(media = base.media.copy(unavailable = base.photos())))
        showCardEditor(object : Agent by sample {
            override fun mediaOnScreen(ids: Set<MediaId>) = Unit
        })
        onNodeWithContentDescription("Could not load").assertExists()
        onNodeWithContentDescription("Loading").assertDoesNotExist()
    }

    @Test
    fun theEditorLetsItsPostsGoWhenItCloses() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        val sample = SampleAgent(DemoClock())
        var asked = emptySet<MediaId>()
        val agent = object : Agent by sample {
            override fun mediaOnScreen(ids: Set<MediaId>) {
                asked = ids
            }
        }
        var open by mutableStateOf(true)
        showCardEditor(agent, open = { open })
        waitUntil { asked.isNotEmpty() }
        open = false
        waitForIdle()
        assertEquals(emptySet(), asked, "the closed editor still asks for posts")
    }

    @Test
    fun aCommandTileDroppedOnTheOtherGridKeepsItsValueInEveryFrameOfTheFlight() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        showCardEditor(cardWithAPhotoAndACommand())
        val grid = grids().detail
        val inFlownTile = hasAnyAncestor(SemanticsMatcher.keyIsDefined(DrawnTileId))
        fun flying(text: String) = onAllNodes(hasText(text) and inFlownTile, useUnmergedTree = true).fetchSemanticsNodes().size
        everyFlightFrame(grid.cellCenter(col = 2, row = 0, cols = 1, rows = 1), grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1)) { frame ->
            assertEquals(0, flying("42%"), "frame $frame of the flight shows the sample percent")
            assertTrue(flying("On") > 0, "frame $frame of the flight lost the command's value")
        }
    }

    @Test
    fun aPhotoTileDroppedOnTheOtherGridKeepsItsPictureInEveryFrameOfTheFlight() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        showCardEditor(cardWithAPhotoAndACommand())
        val grid = grids().detail
        everyFlightFrame(grid.cellCenter(col = 0, row = 0, cols = 2, rows = 2), grids().row.cellCenter(col = 1, row = 0, cols = 2, rows = 1)) { frame ->
            val at = onNodeWithTag(LIFTED_TILE_TAG).fetchSemanticsNode().boundsInRoot.center
            val pixel = onRoot().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()]
            assertEquals(Color.Magenta, pixel, "frame $frame of the flight does not show the posted picture")
        }
    }

    private fun AppModel.photos(): Set<MediaId> = media.items.values.flatten().filter { it.ref.kind == Kind.KIND_PHOTO }.map { it.ref.id }.toSet()

    // Every photo post is one flat magenta picture, so a pixel tells the posted one from a sample.
    private fun cardWithAPhotoAndACommand(): SampleAgent {
        val clock = DemoClock()
        val base = sampleModel(clock.now())
        val me = checkNotNull(base.me)
        val layout = Layout(
            detail = listOf(
                photosTile(place(0, 0, 2, 2)),
                measure("cmd_vpn", place(2, 0, 1, 1), Look(form = Form.FORM_CHIP, label = "VPN")),
            ),
        )
        val content = me.content.copy(main_card = checkNotNull(me.content.main_card).copy(layout = layout))
        val picture = magentaPicture().absolutePath
        val files = base.media.files + base.photos().associateWith { picture }
        return SampleAgent(clock, base.copy(me = me.copy(content = content), media = base.media.copy(files = files)))
    }

    private fun magentaPicture(): File {
        val file = File.createTempFile("editor-flight", ".png").apply { deleteOnExit() }
        Surface.makeRasterN32Premul(PICTURE, PICTURE).use { surface ->
            surface.canvas.clear(MAGENTA)
            surface.makeImageSnapshot().use { file.writeBytes(checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes) }
        }
        return file
    }

    private fun ComposeUiTest.everyFlightFrame(from: Offset, to: Offset, check: ComposeUiTest.(Int) -> Unit) {
        mainClock.autoAdvance = false
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(LONG_PRESS_MS)
        onRoot().performTouchInput { moveTo(to) }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performTouchInput { up() }
        var frames = 0
        while (true) {
            mainClock.advanceTimeByFrame()
            if (onAllNodesWithTag(LIFTED_TILE_TAG).fetchSemanticsNodes().isEmpty()) break
            check(frames++)
            check(frames < MAX_FLIGHT_FRAMES) { "the dropped tile never landed" }
        }
        assertTrue(frames > MIN_FLIGHT_FRAMES, "the drop flew for $frames frames")
    }
}

private const val PICTURE = 64
private const val MAGENTA = 0xFFFF00FF.toInt()
private const val MIN_FLIGHT_FRAMES = 3
private const val MAX_FLIGHT_FRAMES = 200
