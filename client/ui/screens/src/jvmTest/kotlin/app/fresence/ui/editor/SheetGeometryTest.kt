package app.fresence.ui.editor

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val AREA = 1000f
private const val GAP = 8f
private const val PEEK_MIN = 160f
private const val COLLAPSED = 48f
private val HighTile = Rect(left = 0f, top = 100f, right = 100f, bottom = 200f)
private val LowTile = Rect(left = 0f, top = 800f, right = 100f, bottom = 900f)

private fun geometry(gridsHeight: Float = 600f, tile: Rect? = null) =
    SheetGeometry(AREA, gridsHeight, tile, GAP, SheetAnchors(AREA, gridsHeight, PEEK_MIN, COLLAPSED))

class SheetGeometryTest {
    @Test
    fun aListScrollsOnlyAsFarAsATileOutOfItsWindowNeeds() {
        assertEquals(0f, scrollToShow(100f, 200f, AREA, GAP))
        assertEquals(1100f + GAP - AREA, scrollToShow(1000f, 1100f, AREA, GAP))
        assertEquals(-50f - GAP, scrollToShow(-50f, 50f, AREA, GAP))
        assertEquals(300f - GAP, scrollToShow(300f, 300f + AREA, AREA, GAP))
    }

    @Test
    fun aTileUnderTheSheetIsBroughtAboveItByThePan() {
        val sheet = geometry(gridsHeight = 1200f, tile = LowTile)
        val open = sheet.anchors.open
        assertEquals(LowTile.bottom + GAP - (AREA - open), sheet.pan(open, scroll = 0f, anchorOffset = 0f, anchorPeek = 0f))
    }

    @Test
    fun switchingTheTileMovesThePanAndNotTheStops() {
        val high = geometry(gridsHeight = 1200f, tile = HighTile)
        val low = geometry(gridsHeight = 1200f, tile = LowTile)
        SheetStop.entries.forEach { assertEquals(high.anchors.height(it), low.anchors.height(it)) }
        val open = high.anchors.open
        assertEquals(0f, high.pan(open, 0f, 0f, 0f))
        assertEquals(LowTile.bottom + GAP - (AREA - open), low.pan(open, 0f, 0f, 0f))
    }

    @Test
    fun aTileTallerThanTheSpaceAboveTheSheetIsShownFromItsTop() {
        val tall = Rect(left = 0f, top = 300f, right = 100f, bottom = 1200f)
        val sheet = geometry(gridsHeight = 1400f, tile = tall)
        assertEquals(tall.top - GAP, sheet.pan(sheet.anchors.open, scroll = 0f, anchorOffset = 0f, anchorPeek = 0f))
    }

    @Test
    fun panKeepsTheTileBetweenTheTopAndTheSheet() {
        val sheet = geometry(gridsHeight = 1200f, tile = HighTile)
        val settled = sheet.anchors.open
        assertEquals(50f, sheet.pan(settled, scroll = 0f, anchorOffset = 50f, anchorPeek = 0f))
        assertEquals(HighTile.top - GAP, sheet.pan(settled, scroll = 0f, anchorOffset = AREA, anchorPeek = 0f))
        assertEquals(HighTile.bottom + GAP - (AREA - settled), sheet.pan(settled, scroll = 0f, anchorOffset = -AREA, anchorPeek = 0f))
        assertEquals(40f, sheet.pan(settled, scroll = 0f, anchorOffset = 50f, anchorPeek = 10f))
    }

    @Test
    fun panNeverLiftsTheGridsEndAboveTheSheet() {
        val tile = Rect(left = 0f, top = 500f, right = 100f, bottom = 600f)
        val sheet = geometry(gridsHeight = 1200f, tile = tile)
        assertEquals(400f, sheet.pan(settled = 200f, scroll = 0f, anchorOffset = 480f, anchorPeek = 0f))
    }

    @Test
    fun withoutATileThereIsNoPan() {
        assertNull(geometry().pan(settled = 400f, scroll = 0f, anchorOffset = 50f, anchorPeek = 0f))
    }

    @Test
    fun aCarryLowersTheSheetToTheGridsEndButNotBelowOpen() {
        val sheet = geometry(gridsHeight = 900f)
        assertEquals(sheet.anchors.open, sheet.carry(height = 700f, scroll = 0f, shift = 0f))
        assertEquals(400f, sheet.carry(height = 700f, scroll = 300f, shift = 0f))
        assertEquals(300f, sheet.carry(height = 300f, scroll = 300f, shift = 0f))
    }

    @Test
    fun peekRangeReachesTheGridsBottomAboveTheSheet() {
        assertEquals(0f..300f, geometry(gridsHeight = 900f).peekRange(scroll = 0f, pan = 0f, height = 400f, anchorPeek = 0f))
        assertEquals(-100f..200f, geometry(gridsHeight = 900f).peekRange(scroll = 100f, pan = 0f, height = 400f, anchorPeek = 0f))
    }

    @Test
    fun peekRangeKeepsRoomForTheAnchoredPeek() {
        assertEquals(0f..50f, geometry(gridsHeight = 500f).peekRange(scroll = 0f, pan = 0f, height = 400f, anchorPeek = 50f))
    }
}
