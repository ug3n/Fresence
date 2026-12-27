@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.fresence.demo.SampleAgent
import app.fresence.model.scene.CustomTiles
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.platform.Platform
import app.fresence.uikit.SHEET_HANDLE_TAG
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.showSection(section: GallerySection) {
    val name = runBlocking { getString(section.label) }
    val chip = onAllNodes(hasContentDescription(name))
    if (chip.fetchSemanticsNodes().isNotEmpty()) {
        chip.onFirst().performClick()
    } else {
        val lists = onAllNodes(hasScrollToKeyAction())
        lists[lists.fetchSemanticsNodes().lastIndex].performScrollToKey(section.key)
    }
}

@OptIn(ExperimentalTestApi::class)
abstract class EditorCatalogScenes : MainClockTest() {
    companion object {
        const val THUMB_SHARE = 0.35f
        const val CALM_FRAMES = 6
        const val TILES = 0
        const val LIFTED = 1
        const val CATALOG_HOLD_MS = 800L
        const val MOVE_STEPS = 8
        const val FRAME_MS = 16L
        const val SETTLE_MS = 2_000L
        const val ORIGIN_HALF = 24f
        const val WIDE_WIDTH = 1280
        const val WIDE_HEIGHT = 800
        const val MIN_DROPPED = 1
        const val EDGE_INSET = 4f
        const val PHONE_TALL_HEIGHT = 900
        const val ABOVE_SHEET = 2f
        const val GRID_ROWS = 5
    }

    protected fun ComposeUiTest.openGallery(agent: SampleAgent, platform: Platform = TestPlatform, customTiles: CustomTiles? = null) {
        showEditor(agent, platform = platform, customTiles = customTiles)
        mainClock.advanceTimeBy(HOVER_MS)
        if (galleryShown()) return
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(galleryShown(), "the gallery did not open")
    }

    protected fun ComposeUiTest.restLook(): List<List<Rect>> = listOf(
        tileBounds(),
        onAllNodesWithTag(LIFTED_TILE_TAG).fetchSemanticsNodes().map { it.boundsInRoot },
        onAllNodes(hasText("Date")).fetchSemanticsNodes().map { it.boundsInRoot },
        onAllNodesWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot },
    )

    protected fun ComposeUiTest.settle(saved: SampleAgent? = null) {
        fun savedCount() = saved?.layout()?.let { it.row.size + it.detail.size }
        var calm = 0
        var last = restLook()
        repeat(((SETTLE_MS + SAVE_MS) / FRAME_MS).toInt()) {
            mainClock.advanceTimeByFrame()
            val now = restLook()
            calm = if (now == last) calm + 1 else 0
            last = now
            if (calm >= CALM_FRAMES && now[LIFTED].isEmpty() && (saved == null || now[TILES].size == savedCount())) return
        }
    }

    protected fun ComposeUiTest.settleAndSave() {
        settle()
        mainClock.advanceTimeBy(EDITOR_SAVE_DELAY_MS + FRAME_MS)
    }

    protected fun ComposeUiTest.bounds(tag: String): Rect? = onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.boundsInRoot

    protected fun ComposeUiTest.galleryShown(): Boolean {
        if (onAllNodes(hasScrollToKeyAction()).fetchSemanticsNodes().isEmpty()) return false
        runCatching { showSection(GallerySection.OWN) }
        mainClock.advanceTimeBy(FRAME_MS)
        return onAllNodes(hasText("Date")).fetchSemanticsNodes().isNotEmpty()
    }

    protected fun ComposeUiTest.sheetTop(): Float = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    protected fun ComposeUiTest.tileBounds(): List<Rect> = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().map {
        Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat()))
    }

    protected fun ComposeUiTest.firstClock(): Rect = tileBounds().let { all -> all.filter { it.width < all.minOf { t -> t.width } + 1f } }.minBy {
        it.top +
            it.left
    }

    protected fun ComposeUiTest.gridTop(): Float = firstClock().top

    protected fun ComposeUiTest.droppedDate(): Rect? = tileBounds().let { all -> all.firstOrNull { it.width > all.minOf { t -> t.width } * 1.5f } }

    protected fun ComposeUiTest.detailCell(col: Int, row: Int, cols: Int): Offset {
        val static = grids().detail
        val first = firstClock().topLeft
        return first + static.cellCenter(col = col, row = row, cols = cols, rows = 1) - static.topLeft
    }

    protected fun ComposeUiTest.throwSheetTo(y: Float) {
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { swipe(handle, Offset(handle.x, y), durationMillis = 500) }
        settle()
    }

    protected fun ComposeUiTest.dateThumb(): Offset = offerThumb("Date")

    protected fun ComposeUiTest.offerThumb(title: String): Offset {
        val paused = !mainClock.autoAdvance
        mainClock.autoAdvance = true
        onNodeWithText(title).performScrollTo()
        mainClock.autoAdvance = !paused
        mainClock.advanceTimeBy(FRAME_MS)
        val offer = onNodeWithText(title).fetchSemanticsNode().boundsInRoot
        return Offset(offer.center.x, offer.top + offer.height * THUMB_SHARE)
    }

    protected fun ComposeUiTest.glide(from: Offset, to: Offset) {
        for (step in 1..MOVE_STEPS) {
            onRoot().performTouchInput { moveTo(from + (to - from) * (step / MOVE_STEPS.toFloat()), delayMillis = FRAME_MS) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
    }

    protected fun ComposeUiTest.dragDate(to: Offset, release: Boolean = true) = dragOffer("Date", to, release)

    protected fun ComposeUiTest.dragOffer(title: String, to: Offset, release: Boolean = true) {
        val from = offerThumb(title)
        val top = onAllNodesWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        if (top != null && to.y >= top && to.y < grids().detail.let { it.topLeft.y + it.step * GRID_ROWS }) {
            val above = Offset(from.x, top - ABOVE_SHEET)
            glide(from, above)
            settle()
            glide(above, to)
        } else {
            glide(from, to)
        }
        if (!release) return
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(FRAME_MS)
    }
}
