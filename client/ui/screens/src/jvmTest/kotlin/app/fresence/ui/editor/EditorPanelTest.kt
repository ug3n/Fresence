package app.fresence.ui.editor

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.VideoFile
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.captureToImage
import fresence.content.v1.ElementRef
import fresence.content.v1.MeasureTile
import fresence.content.v1.TextTile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration

private const val QUICK_SLIDE_SHARE = 0.8f
private const val QUICK_STEP_SHARE = 0.3f
private const val QUICK_LEAVE_DP = 120
private const val SWAP_FRAMES = 60
private const val PANE_WIDTH = 1200
private const val LOW_PANE_HEIGHT = 420
private const val NOTE = "Back at six"
private const val LINK = "https://example.com/cat.png"
private const val SHARE_LINK = "https://photos.app.goo.gl/UbRo2PEzKSsNgxVw5"
private const val SHARED_PICTURE = "https://lh3.googleusercontent.com/pw/AP1Gcz=w1080"

private object FilePlatform : BarePlatform() {
    override val clipMaker = object : ClipMaker {
        override suspend fun open(file: String): VideoFile? = null

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = error("not used")

        override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()
    }
}

@OptIn(ExperimentalTestApi::class)
class EditorPanelTest : MainClockTest() {
    @Test
    fun aTilePressedOnTheHomeCardIsSelectedAndInViewWhenTheEditorOpensOnAComputer() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val note = WireWidget(id = "note", text = TextTile(text = NOTE)).at(col = 0, row = 3)
        runBlocking { agent.setLayout(row = listOf(Clock1), detail = List(3) { Clock1.at(col = 0, row = it) } + note) }
        runDesktopOnMainClock(PANE_WIDTH, LOW_PANE_HEIGHT) {
            showCardEditor(agent, layoutClass = LayoutClass.DESKTOP, openOn = "note")
            waitForIdle()
            onNode(hasSetTextAction() and hasText(NOTE)).assertExists()
            val tile = onNode(SemanticsMatcher.expectValue(RememberedTileId, "note"), useUnmergedTree = true)
            val whole = tile.fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }
            assertTrue(whole.top >= 0f && whole.bottom <= LOW_PANE_HEIGHT, "the selected tile is at $whole of $LOW_PANE_HEIGHT")
        }
    }

    @Test
    fun backgroundLinkOfOneTileIsNotOfferedToAnother() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val second = Clock1.at(col = 1, row = 0, cols = 1, rows = 1)
        runBlocking { agent.setLayout(row = listOf(Clock1, second)) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun openPanelOf(col: Int) {
                onRoot().performTouchInput { click(grids().row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
                mainClock.advanceTimeBy(HOVER_MS)
            }
            openPanelOf(col = 0)
            onNodeWithContentDescription("Link").performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            onNode(hasSetTextAction()).performTextInput(LINK)
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText(LINK).assertExists()
            openPanelOf(col = 1)
            onNodeWithContentDescription("Link").performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText(LINK).assertDoesNotExist()
        }
    }

    @Test
    fun aPanelOfAnotherTileAppearsInPlaceInsteadOfSlidingItsFieldsOutOfAClip() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val note = WireWidget(text = TextTile(text = NOTE)).at(col = 1, row = 0)
        runBlocking { agent.setLayout(row = listOf(Clock1, note)) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun tap(col: Int) = onRoot().performTouchInput { click(grids().row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
            fun assertInPlace(col: Int, field: SemanticsMatcher) {
                tap(col)
                val places = List(SWAP_FRAMES) {
                    mainClock.advanceTimeByFrame()
                    onAllNodes(field).fetchSemanticsNodes().map { it.positionInRoot to it.size }
                }.flatten().distinct()
                assertEquals(1, places.size, "the field was drawn at $places")
            }
            tap(col = 0)
            mainClock.advanceTimeBy(HOVER_MS)
            assertInPlace(col = 1, hasSetTextAction() and hasText(NOTE))
            assertInPlace(col = 0, hasContentDescription("Link"))
        }
    }

    @Test
    fun aPanelOfAnotherTileIsWholeOnItsFirstFrameInsteadOfFadingInFromAnEmptySheet() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val note = WireWidget(text = TextTile(text = NOTE)).at(col = 1, row = 0)
        runBlocking { agent.setLayout(row = listOf(Clock1, note)) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun tap(col: Int) = onRoot().performTouchInput { click(grids().row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
            fun panelPixels(): List<Int> {
                val top = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom.toInt()
                val pixels = onRoot().captureToImage().toPixelMap()
                return (top until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y].toArgb() } }
            }
            fun assertWholeAtOnce(col: Int, field: SemanticsMatcher) {
                tap(col)
                var frames = 0
                while (onAllNodes(field).fetchSemanticsNodes().isEmpty()) {
                    check(++frames < SWAP_FRAMES) { "the panel never arrived" }
                    mainClock.advanceTimeByFrame()
                }
                val first = panelPixels()
                mainClock.advanceTimeBy(HOVER_MS)
                val rest = panelPixels()
                assertEquals(rest.size, first.size, "the sheet moved with the swap")
                val differing = first.indices.count { first[it] != rest[it] }
                assertEquals(0, differing, "$differing of ${rest.size} panel pixels were not yet drawn on the first frame")
            }
            tap(col = 0)
            mainClock.advanceTimeBy(HOVER_MS)
            assertWholeAtOnce(col = 1, hasSetTextAction() and hasText(NOTE))
            assertWholeAtOnce(col = 0, hasContentDescription("Link"))
        }
    }

    @Test
    fun aTileSelectedAfterABatteryTileOpensItsPanel() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        mainClock.autoAdvance = false
        showCardEditor(SampleAgent(app.fresence.demo.DemoClock()))
        for (tile in listOf("81%", "Last Tram")) {
            onAllNodesWithText(tile, substring = true).onFirst().performClick()
            mainClock.advanceTimeBy(HOVER_MS)
        }
        onNodeWithContentDescription("Link").assertExists()
    }

    @Test
    fun theIconIsPickedOnlyForValuesWithoutAnOwnSymbol() {
        fun value(source: String) = WireWidget(measure = MeasureTile(ref = ElementRef(element = source))).at(0, 0, 2, 1)
        assertTrue(value("mood").picksIcon)
        assertFalse(value("cpu").picksIcon)
        assertFalse(value("battery").picksIcon)
    }
}
