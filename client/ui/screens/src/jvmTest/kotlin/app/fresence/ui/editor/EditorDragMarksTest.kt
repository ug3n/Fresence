@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.uikit.captureToImage
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.retreatProblem
import fresence.content.v1.MediaTile
import kotlinx.coroutines.runBlocking
import kotlin.math.absoluteValue
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val PHONE_PX_WIDTH = 393
private const val PHONE_PX_HEIGHT = 864
private const val CARD_ROW_TILES = 3
private const val CARD_DETAIL_ROWS = 8
private const val TOP_MARGIN = 6f
private const val SCROLL_SWIPE_FROM = 150f
private const val CARRY_FRAMES_PER_STEP = 4
private const val SHEET_HALF = 0.45f
private const val LOOK_TOLERANCE = 0.15f
private const val RETURN_FRAMES = 130
private const val RETURN_TOLERANCE = 40f
private const val BLINK_SHARE = 0.02f
private const val REMOVE_FRAMES = 40
private const val SAMPLE_TRACK = "Last Tram Aquarium"
private const val BLINK_GRID = 4

@OptIn(ExperimentalTestApi::class)
class EditorDragMarksTest : EditorCatalogScenes() {
    private fun runPhone(block: ComposeUiTest.() -> Unit) = runDesktopOnMainClock(PHONE_PX_WIDTH, PHONE_PX_HEIGHT) { block() }

    private fun agentWith(row: List<WireWidget>, detail: List<WireWidget>): SampleAgent {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = row, detail = detail, commands = emptyList()) }
        return agent
    }

    private fun fullCard(): SampleAgent = agentWith(
        row = (0 until CARD_ROW_TILES).map { Clock1.at(col = it, row = 0) },
        detail = (0 until CARD_DETAIL_ROWS).flatMap { r -> (0 until 4).map { c -> Clock1.at(col = c, row = r) } },
    )

    private fun ComposeUiTest.openOnTheRowGap() {
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1)) }
        settle()
        check(galleryShown()) { "the gallery did not open" }
    }

    private fun ComposeUiTest.cardTop(): Float = tileBounds().minOf { it.top }

    private fun ComposeUiTest.texts(text: String, inside: String): Int =
        onAllNodes(hasText(text) and (hasTestTag(inside) or hasAnyAncestor(hasTestTag(inside)))).fetchSemanticsNodes().size

    @Test
    fun aCatalogTileCarriedToTheTopDoesNotJumpTheCard() = runPhone {
        mainClock.autoAdvance = false
        showEditor(fullCard())
        openOnTheRowGap()
        val card = grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1)
        onRoot().performTouchInput { swipe(Offset(card.x, SCROLL_SWIPE_FROM), Offset(card.x, 0f), durationMillis = 300) }
        settle()
        val from = dateThumb()
        val top = Offset(card.x, TOP_MARGIN)
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        val held = cardTop()
        val grid = mutableListOf<Float>()
        for (step in 1..MOVE_STEPS) {
            onRoot().performTouchInput { moveTo(from + (top - from) * (step / MOVE_STEPS.toFloat()), delayMillis = FRAME_MS) }
            repeat(CARRY_FRAMES_PER_STEP) {
                mainClock.advanceTimeBy(FRAME_MS)
                grid += cardTop()
            }
        }
        onRoot().performTouchInput { up() }
        settle()
        jumpProblem("card top", grid.zipWithNext { a, b -> (b - a).absoluteValue })?.let { fail(it) }
        retreatProblem("card top", grid)?.let { fail(it) }
        val moved = grid.maxOf { (it - held).absoluteValue }
        assertTrue(moved < 1f, "the card moved by $moved while a catalog tile was carried to the top: grid top ${grid.map { it.toInt() }}, held at $held")
    }

    @Test
    fun liftingACatalogTileDoesNotJumpItsLook() = runPhone {
        mainClock.autoAdvance = false
        showEditor(fullCard())
        openOnTheRowGap()
        val from = dateThumb()
        val thumb = onNodeWithTag("$OFFER_TILE_TAG:Date", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(from) }
        val looks = mutableListOf<Rect>()
        repeat((CATALOG_HOLD_MS / FRAME_MS).toInt() * 2) {
            mainClock.advanceTimeBy(FRAME_MS)
            bounds(LIFTED_TILE_TAG)?.let { looks += it }
        }
        onRoot().performTouchInput { up() }
        settle()
        assertTrue(looks.isNotEmpty(), "no tile was lifted")
        val first = looks.first()
        val aspect = { r: Rect -> r.width / r.height }
        assertTrue(
            (aspect(first) / aspect(thumb) - 1f).absoluteValue < LOOK_TOLERANCE,
            "the lifted tile starts as $first, a different shape than its thumbnail $thumb",
        )
        jumpProblem("lifted width", looks.zipWithNext { a, b -> (b.width - a.width).absoluteValue })?.let { fail(it) }
        jumpProblem("lifted height", looks.zipWithNext { a, b -> (b.height - a.height).absoluteValue })?.let { fail(it) }
    }

    @Test
    fun aWideCatalogTileOverAFullGridPushesTheCoveredTileOut() = runPhone {
        val full = (0 until 4).flatMap { r -> (0 until 4).map { c -> Clock1.at(col = c, row = r) } }
        val agent = agentWith(row = (0 until CARD_ROW_TILES).map { Clock1.at(col = it, row = 0) }, detail = full)
        mainClock.autoAdvance = false
        showEditor(agent)
        openOnTheRowGap()
        throwSheetTo(PHONE_PX_HEIGHT * SHEET_HALF)
        val from = dateThumb()
        val target = detailCell(col = 1, row = 1, cols = 2)
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        glide(from, target)
        settle()
        onRoot().performTouchInput { up() }
        settleAndSave()
        val layout = agent.layout().detail
        assertTrue(layout.any { it.gridPlace.cols == 2 }, "the wide tile did not land on the full grid: ${layout.map { it.gridPlace }}")
        assertTrue(layout.size < full.size + 1, "no covered tile was pushed out: ${layout.size} tiles of ${full.size} and the dropped one")
    }

    @Test
    fun aRefusedCatalogTileReturnsToWhereItsThumbnailIsNow() = runPhone {
        mainClock.autoAdvance = false
        showEditor(fullCard())
        openOnTheRowGap()
        val from = dateThumb()
        val refused = Offset(2f, PHONE_PX_HEIGHT / 3f)
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        glide(from, grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1))
        settle()
        glide(grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1), refused)
        settle()
        onRoot().performTouchInput { up() }
        val flight = mutableListOf<Rect>()
        repeat(RETURN_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            onAllNodesWithTag(LIFTED_TILE_TAG).fetchSemanticsNodes().lastOrNull()?.let { flight += it.boundsInRoot }
        }
        val home = onNodeWithTag("$OFFER_TILE_TAG:Date", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        assertTrue(flight.isNotEmpty(), "no tile flew back")
        val end = flight.last().center
        assertTrue(
            (end - home).getDistance() < RETURN_TOLERANCE,
            "the tile flies to ${flight.last()} but its thumbnail is at $home, tile centers ${flight.map {
                "${it.center.x.toInt()},${it.center.y.toInt()}"
            }}",
        )
        jumpProblem("return step", flight.zipWithNext { a, b -> (b.center - a.center).getDistance() })?.let { fail(it) }
        retreatProblem("distance to the thumbnail", flight.map { (it.center - home).getDistance() })?.let { fail(it) }
    }

    @Test
    @Ignore("not reproduced on the base commit: no pixel change of the media tile after a removal in the JVM harness; the fade is seen only on the phone")
    fun removingATileDoesNotHandItsNeighboursStateToAnother() = runPhone {
        val agent = agentWith(row = listOf(Clock1.at(col = 0, row = 0), WireWidget(media = MediaTile()).at(col = 1, row = 0)), detail = emptyList())
        mainClock.autoAdvance = false
        showEditor(agent, platform = DesktopSourcesPlatform)
        val rest = tileBounds().last()
        val before = onRoot().captureToImage().toPixelMap()
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        onNodeWithContentDescription("Remove").performTouchInput { click() }
        val changed = mutableListOf<Float>()
        repeat(REMOVE_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            val shot = onRoot().captureToImage().toPixelMap()
            val spots = (0 until BLINK_GRID).flatMap { i ->
                (0 until BLINK_GRID).map { j ->
                    Offset(
                        rest.left + rest.width * (i + 0.5f) / BLINK_GRID,
                        rest.top + rest.height * (j + 0.5f) / BLINK_GRID,
                    )
                }
            }
            changed += spots.count { p -> shot[p.x.toInt(), p.y.toInt()] != before[p.x.toInt(), p.y.toInt()] } / spots.size.toFloat()
        }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(1, agent.layout().row.size, "the clock was not removed")
        assertTrue(
            changed.all {
                it < BLINK_SHARE
            },
            "the neighbour that was not touched changed after the removal, share of its pixels per frame: ${changed.map { "%.2f".format(it) }}",
        )
    }

    @Test
    fun aDroppedMediaTileKeepsItsFace() = runPhone {
        val agent = agentWith(row = listOf(Clock1.at(col = 0, row = 0)), detail = emptyList())
        mainClock.autoAdvance = false
        showEditor(agent, platform = DesktopSourcesPlatform)
        openOnTheRowGap()
        onNode(hasScrollToKeyAction()).performScrollToKey(GalleryGroup.ACTIVITY.name)
        mainClock.advanceTimeBy(HOVER_MS)
        val target = grids().detail.cellCenter(col = 1, row = 0, cols = 2, rows = 1)
        dragOffer("Music and video", to = target, release = false)
        settle()
        val carried = texts(SAMPLE_TRACK, LIFTED_TILE_TAG) > 0
        onRoot().performTouchInput { up() }
        settleAndSave()
        val placed = texts(SAMPLE_TRACK, GRID_TILE_TAG) > 0
        assertTrue(agent.layout().detail.any { it.media != null } || agent.layout().row.any { it.media != null }, "the media tile did not land")
        assertEquals(carried, placed, "the carried media tile shows the sample track: $carried, the dropped one: $placed")
    }

    @Test
    fun switchingTheSelectedTileDoesNotMoveTheSheet() = runPhone {
        mainClock.autoAdvance = false
        showEditor(fullCard())
        val ordered = { tileBounds().sortedWith(compareBy({ it.top.toInt() }, { it.left })) }
        onRoot().performTouchInput { click(ordered()[CARD_ROW_TILES].center) }
        settle()
        val sheet = mutableListOf(sheetTop())
        for (pick in listOf<(List<Rect>) -> Rect>({ tiles -> tiles.last { it.bottom < sheetTop() } }, { tiles -> tiles.first { it.top > 0f } })) {
            val target = pick(ordered()).center
            onRoot().performTouchInput { click(target) }
            repeat(CARRY_FRAMES_PER_STEP * MOVE_STEPS) {
                mainClock.advanceTimeBy(FRAME_MS)
                sheet += sheetTop()
            }
        }
        val moved = sheet.maxOf { (it - sheet.first()).absoluteValue }
        assertTrue(moved < 1f, "the sheet moved by $moved while another tile was selected: ${sheet.map { it.toInt() }.distinct()}")
    }
}
