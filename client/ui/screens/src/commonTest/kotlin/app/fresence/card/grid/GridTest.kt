package app.fresence.card.grid

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.SpanLayout
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.geometry.spanLayout
import app.fresence.card.media.MediaTile
import app.fresence.card.tile.cols
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.rows
import app.fresence.card.tile.source
import app.fresence.card.tile.withGridPlace
import app.fresence.ui.editor.TileEdge
import app.fresence.ui.editor.canStretch
import app.fresence.ui.editor.carriedAcross
import app.fresence.ui.editor.collapsed
import app.fresence.ui.editor.fittedInto
import app.fresence.ui.editor.fitting
import app.fresence.ui.editor.moveOrSwap
import app.fresence.ui.editor.moved
import app.fresence.ui.editor.newerOut
import app.fresence.ui.editor.placeFor
import app.fresence.ui.editor.placementByPushing
import app.fresence.ui.editor.pushedOut
import app.fresence.ui.editor.resized
import app.fresence.ui.editor.stretchedEdge
import app.fresence.ui.editor.swapped
import app.fresence.ui.editor.withoutPushedOut
import fresence.content.v1.BatteryTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Form
import fresence.content.v1.MediaTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import fresence.content.v1.Place as WirePlace

class GridTest {
    @Test
    fun spanLayoutFollowsTheTileSize() {
        assertEquals(SpanLayout.CELL, spanLayout(1, 1))
        assertEquals(SpanLayout.WIDE, spanLayout(2, 1))
        assertEquals(SpanLayout.SQUARE, spanLayout(2, 2))
        assertEquals(SpanLayout.LONG, spanLayout(4, 1))
    }

    private fun widget(col: Int, row: Int, cols: Int, rows: Int) =
        Widget(place = WirePlace(col = col, row = row, cols = cols, rows = rows), media = MediaTile(), forms = listOf(Form.FORM_VINYL))

    private val media = widget(0, 0, 2, 2)
    private val window = widget(2, 0, 2, 1)
    private val row = listOf(media, window)

    @Test
    fun placeMustStayInsideTheGrid() {
        assertTrue(Place(col = 0, row = 0, cols = 4, rows = 1).fitsIn(GridKind.ROW))
        assertFalse(Place(col = 0, row = 0, cols = 4, rows = 2).fitsIn(GridKind.ROW))
        assertTrue(Place(col = 0, row = 1, cols = 4, rows = 2).fitsIn(GridKind.DETAIL))
        assertFalse(Place(col = 3, row = 0, cols = 2, rows = 1).fitsIn(GridKind.DETAIL))
        assertFalse(Place(col = 1, row = 0, cols = Int.MAX_VALUE, rows = 1).fitsIn(GridKind.DETAIL))
        assertFalse(Place(col = 0, row = 1, cols = 1, rows = Int.MAX_VALUE).fitsIn(GridKind.DETAIL))
    }

    @Test
    fun widgetsTouchingAtAnEdgeDoNotOverlap() {
        assertFalse(media.gridPlace.overlaps(window.gridPlace))
        assertTrue(media.gridPlace.overlaps(Place(col = 1, row = 1, cols = 2, rows = 1)))
    }

    @Test
    fun newWidgetTakesTheFirstFreeSlotOfItsSize() {
        assertEquals(Place(col = 2, row = 1, cols = 2, rows = 1), row.placeFor(GridSize(2, 1), GridKind.DETAIL))
    }

    @Test
    fun newWidgetDoesNotShrinkToFit() {
        val crowded = listOf(widget(0, 0, 2, 1), widget(2, 0, 1, 1))
        assertNull(crowded.placeFor(GridSize(2, 1), GridKind.ROW))
        assertEquals(Place(col = 3, row = 0, cols = 1, rows = 1), crowded.placeFor(GridSize(1, 1), GridKind.ROW))
    }

    @Test
    fun newWidgetOnAChosenCellStartsThere() {
        assertEquals(Place(col = 3, row = 1, cols = 1, rows = 1), row.placeFor(GridSize(1, 1), GridKind.DETAIL, at = 3 to 1))
        assertEquals(Place(col = 2, row = 1, cols = 2, rows = 1), row.placeFor(GridSize(2, 1), GridKind.DETAIL, at = 3 to 1))
    }

    @Test
    fun wideWidgetOnAChosenCellPushesTheNeighbourAside() {
        val cells = listOf(widget(0, 0, 1, 1), widget(2, 0, 1, 1))
        val placed = cells.placementByPushing(GridSize(2, 1), GridKind.DETAIL, at = 1 to 0)
        assertEquals(Place(col = 1, row = 0, cols = 2, rows = 1), placed?.place)
        assertEquals(listOf(Place(col = 0, row = 0, cols = 1, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1)), placed?.widgets?.map { it.gridPlace })
    }

    @Test
    fun neighbourPushedOffTheWallMovesToTheNearestFreePlace() {
        val cells = listOf(widget(0, 0, 1, 1), widget(2, 0, 1, 1), widget(3, 0, 1, 1))
        val placed = cells.placementByPushing(GridSize(2, 1), GridKind.DETAIL, at = 1 to 0)
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 1, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1), Place(col = 3, row = 1, cols = 1, rows = 1)),
            placed?.widgets?.map { it.gridPlace },
        )
    }

    @Test
    fun wideWidgetOnTheLastColumnStartsOneCellEarlier() {
        val cells = listOf(widget(2, 0, 1, 1))
        val placed = cells.placementByPushing(GridSize(2, 1), GridKind.DETAIL, at = 3 to 0)
        assertEquals(Place(col = 2, row = 0, cols = 2, rows = 1), placed?.place)
        assertEquals(Place(col = 1, row = 0, cols = 1, rows = 1), placed?.widgets?.single()?.gridPlace)
    }

    @Test
    fun pushingWithNowhereToPutTheNeighbourIsRefused() {
        val full = listOf(widget(0, 0, 1, 1), widget(2, 0, 1, 1), widget(3, 0, 1, 1))
        assertNull(full.placementByPushing(GridSize(2, 1), GridKind.ROW, at = 1 to 0))
    }

    @Test
    fun pushingStartsOnlyFromAnEmptyCell() {
        assertNull(row.placementByPushing(GridSize(2, 1), GridKind.DETAIL, at = 0 to 0))
    }

    @Test
    fun moveIntoAnotherWidgetIsRejected() {
        assertNull(row.moved(1, col = 1, row = 0, GridKind.DETAIL))
        assertEquals(Place(col = 2, row = 1, cols = 2, rows = 1), row.moved(1, col = 2, row = 1, GridKind.DETAIL)?.get(1)?.gridPlace)
    }

    @Test
    fun dropOnAnotherWidgetSwapsThemWhenSizesAllow() {
        val swapped = row.moveOrSwap(0, col = 2, row = 0, GridKind.DETAIL)
        assertEquals(Place(col = 2, row = 0, cols = 2, rows = 2), swapped?.get(0)?.gridPlace)
        assertEquals(Place(col = 0, row = 0, cols = 2, rows = 1), swapped?.get(1)?.gridPlace)
        val pair = listOf(widget(0, 0, 2, 1), widget(2, 0, 2, 1))
        assertNull(pair.swapped(0, col = 3, row = 0, GridKind.ROW))
        assertEquals(Place(col = 2, row = 0, cols = 2, rows = 1), pair.swapped(0, col = 2, row = 0, GridKind.ROW)?.get(0)?.gridPlace)
    }

    @Test
    fun dropOnSeveralWidgetsPushesThemTowardTheVacatedPlace() {
        val board = listOf(widget(0, 0, 3, 2), widget(3, 0, 1, 2), widget(2, 2, 2, 1))
        assertEquals(
            listOf(Place(col = 0, row = 1, cols = 3, rows = 2), Place(col = 3, row = 1, cols = 1, rows = 2), Place(col = 2, row = 0, cols = 2, rows = 1)),
            board.moveOrSwap(2, col = 2, row = 0, GridKind.DETAIL)?.map { it.gridPlace },
        )
    }

    @Test
    fun dropPushesAlongTheSecondAxisWhenTheMainOneHasNoRoom() {
        val columns = listOf(widget(0, 0, 1, 4), widget(1, 0, 1, 4), widget(2, 3, 2, 1))
        assertEquals(
            listOf(Place(col = 2, row = 0, cols = 1, rows = 4), Place(col = 3, row = 0, cols = 1, rows = 4), Place(col = 0, row = 0, cols = 2, rows = 1)),
            columns.moveOrSwap(2, col = 0, row = 0, GridKind.DETAIL)?.map { it.gridPlace },
        )
    }

    @Test
    fun dropWithNoRoomToPushIsRejected() {
        val full = listOf(widget(0, 0, 3, 1), widget(3, 0, 1, 1))
        assertNull(full.moveOrSwap(1, col = 2, row = 0, GridKind.ROW))
    }

    @Test
    fun widgetMayMoveOverItsOwnOldPlace() {
        assertEquals(Place(col = 1, row = 0, cols = 2, rows = 2), listOf(media).moved(0, col = 1, row = 0, GridKind.DETAIL)?.single()?.gridPlace)
    }

    @Test
    fun resizeIsLimitedByNeighboursAndGridEdges() {
        assertNull(row.resized(0, GridSize(3, 2), GridKind.DETAIL))
        assertNull(row.resized(1, GridSize(2, 5), GridKind.DETAIL))
        assertEquals(Place(col = 2, row = 0, cols = 2, rows = 2), row.resized(1, GridSize(2, 2), GridKind.DETAIL)?.get(1)?.gridPlace)
    }

    @Test
    fun stretchPushesNeighboursAlongTheGrowthInAChain() {
        val cells = listOf(widget(0, 0, 1, 1), widget(1, 0, 1, 1), widget(2, 0, 1, 1))
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 2, rows = 1), Place(col = 2, row = 0, cols = 1, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1)),
            cells.stretchedEdge(0, TileEdge.RIGHT, 1, GridKind.ROW).map { it.gridPlace },
        )
    }

    @Test
    fun aBatteryTileStretchesOnlyToASizeItsDeviceCountTakes() {
        val ids = listOf("a", "b", "c", "d").map { it.encodeUtf8() }
        fun battery(count: Int, col: Int, row: Int, cols: Int, rows: Int) =
            Widget(place = WirePlace(col = col, row = row, cols = cols, rows = rows), battery = BatteryTile(devices = ids.take(count)))

        val two = listOf(battery(2, 0, 0, 1, 1))
        assertEquals(Place(col = 0, row = 0, cols = 2, rows = 1), two.stretchedEdge(0, TileEdge.RIGHT, 3, GridKind.ROW)[0].gridPlace)
        assertFalse(two.canStretch(0, TileEdge.BOTTOM, GridKind.DETAIL))

        val four = listOf(widget(0, 0, 1, 2), battery(4, 1, 0, 2, 2), widget(3, 0, 1, 2))
        assertEquals(GridSize(2, 2), four.stretchedEdge(0, TileEdge.RIGHT, 1, GridKind.DETAIL)[1].gridPlace.size)
    }

    @Test
    fun aComputerTileDoesNotSquishBelowAColumnPerPart() {
        val two = listOf(Widget(place = WirePlace(col = 0, row = 0, cols = 2, rows = 1), computer = ComputerTile(elements = listOf("cpu", "memory"))))
        assertSame(two, two.stretchedEdge(0, TileEdge.RIGHT, 0, GridKind.ROW))
        assertFalse(two.canStretch(0, TileEdge.RIGHT, GridKind.ROW))
        assertFalse(two.canStretch(0, TileEdge.BOTTOM, GridKind.DETAIL))
    }

    @Test
    fun stretchDownPushesTheWidgetBelowDown() {
        val column = listOf(widget(0, 0, 1, 1), widget(0, 1, 1, 1))
        assertEquals(Place(col = 0, row = 2, cols = 1, rows = 1), column.stretchedEdge(0, TileEdge.BOTTOM, 1, GridKind.DETAIL)[1].gridPlace)
    }

    @Test
    fun stretchPushesEachNeighbourByWhereItStands() {
        val corner = listOf(widget(0, 0, 1, 1), widget(1, 0, 1, 1), widget(0, 1, 1, 1))
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 2, rows = 2), Place(col = 2, row = 0, cols = 1, rows = 1), Place(col = 0, row = 2, cols = 1, rows = 1)),
            corner.stretchedEdge(0, TileEdge.RIGHT, 1, GridKind.DETAIL).stretchedEdge(0, TileEdge.BOTTOM, 1, GridKind.DETAIL).map { it.gridPlace },
        )
    }

    @Test
    fun neighbourPushedOffTheEdgeTakesTheNearestFreeSpot() {
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 3, rows = 2), Place(col = 2, row = 2, cols = 2, rows = 1)),
            row.stretchedEdge(0, TileEdge.RIGHT, 2, GridKind.DETAIL).map { it.gridPlace },
        )
    }

    @Test
    fun stretchWithNoRoomForNeighboursStopsAtTheLastSizeThatFits() {
        val full = listOf(widget(0, 0, 1, 1), widget(2, 0, 1, 1), widget(3, 0, 1, 1))
        assertEquals(Place(col = 0, row = 0, cols = 2, rows = 1), full.stretchedEdge(0, TileEdge.RIGHT, 2, GridKind.ROW)[0].gridPlace)
        assertEquals(full.drop(1), full.stretchedEdge(0, TileEdge.RIGHT, 2, GridKind.ROW).drop(1))
    }

    @Test
    fun pushedOutTilesStackOnlyInTheirOwnLane() {
        val before = listOf(widget(2, 2, 1, 1), widget(3, 3, 1, 1), widget(2, 3, 1, 1))
        val out = before.map { it.withGridPlace(it.gridPlace.copy(row = GridKind.DETAIL.rows)) }
        assertEquals(listOf(0, 0, 1), out.indices.map { out.newerOut(it, before, TileEdge.BOTTOM, GridKind.DETAIL) })
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun pushOutParksTilesThatHitTheWallBehindIt() {
        val full = listOf(widget(0, 0, 2, 1), widget(2, 0, 1, 1), widget(3, 0, 1, 1))
        val one = full.pushedOut(0, TileEdge.RIGHT, 2, GridKind.ROW)!!
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 3, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1), Place(col = 4, row = 0, cols = 1, rows = 1)),
            one.map {
                it.gridPlace
            },
        )
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 3, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1)),
            one.withoutPushedOut(GridKind.ROW).map {
                it.gridPlace
            },
        )
        assertEquals(1, full.pushedOut(0, TileEdge.RIGHT, 3, GridKind.ROW)!!.withoutPushedOut(GridKind.ROW).size)
    }

    @Test
    fun pushedOutTileKeepsTheSizeItWasCutTo() {
        val below = listOf(widget(2, 0, 2, 2), widget(0, 2, 4, 2))
        assertEquals(Place(col = 0, row = 4, cols = 4, rows = 1), below.pushedOut(0, TileEdge.BOTTOM, 3, GridKind.DETAIL)!![1].gridPlace)
        val beside = listOf(widget(0, 0, 2, 2), widget(2, 0, 2, 2))
        assertEquals(Place(col = 4, row = 0, cols = 1, rows = 2), beside.pushedOut(0, TileEdge.RIGHT, 3, GridKind.DETAIL)!![1].gridPlace)
        val above = listOf(widget(0, 2, 2, 2), widget(0, 0, 2, 2))
        assertEquals(Place(col = 0, row = -1, cols = 2, rows = 1), above.pushedOut(0, TileEdge.TOP, 0, GridKind.DETAIL)!![1].gridPlace)
        val before = listOf(widget(2, 0, 2, 2), widget(0, 0, 2, 2))
        assertEquals(Place(col = -1, row = 0, cols = 1, rows = 2), before.pushedOut(0, TileEdge.LEFT, 0, GridKind.DETAIL)!![1].gridPlace)
    }

    @Test
    fun pushedOutSingleRowTileKeepsItsSize() {
        val strips = listOf(widget(2, 0, 2, 2), widget(0, 2, 4, 1), widget(0, 3, 4, 1))
        assertEquals(Place(col = 0, row = 4, cols = 4, rows = 1), strips.pushedOut(0, TileEdge.BOTTOM, 3, GridKind.DETAIL)!![2].gridPlace)
    }

    @Test
    fun pushOutIsNothingWhenEveryoneStillFits() {
        val pair = listOf(widget(0, 0, 1, 1), widget(1, 0, 3, 1))
        assertNull(pair.pushedOut(0, TileEdge.RIGHT, 2, GridKind.ROW))
        assertNull(listOf(widget(1, 0, 1, 1), widget(0, 0, 1, 1)).pushedOut(0, TileEdge.LEFT, 1, GridKind.ROW))
    }

    @Test
    fun pushOutUpParksAboveTheGrid() {
        val column = listOf(widget(0, 0, 1, 1), widget(0, 1, 1, 1), widget(0, 2, 1, 1), widget(0, 3, 1, 1))
        assertEquals(Place(col = 0, row = -1, cols = 1, rows = 1), column.pushedOut(3, TileEdge.TOP, 0, GridKind.DETAIL)!![0].gridPlace)
    }

    @Test
    fun stretchWithNoRoomToPushSqueezesTheNeighbour() {
        val pair = listOf(widget(0, 0, 1, 1), widget(1, 0, 3, 1))
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 3, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1)),
            pair.stretchedEdge(0, TileEdge.RIGHT, 2, GridKind.ROW).map { it.gridPlace },
        )
    }

    @Test
    fun aOneCellNeighbourMovesOverAndTheNextOneIsSqueezed() {
        val three = listOf(widget(0, 0, 1, 1), widget(1, 0, 1, 1), widget(2, 0, 2, 1))
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 2, rows = 1), Place(col = 2, row = 0, cols = 1, rows = 1), Place(col = 3, row = 0, cols = 1, rows = 1)),
            three.stretchedEdge(0, TileEdge.RIGHT, 1, GridKind.ROW).map { it.gridPlace },
        )
    }

    @Test
    fun stretchUpSqueezesTheWidgetAboveInAFullGrid() {
        val full = listOf(widget(0, 0, 4, 3), widget(0, 3, 4, 1))
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 4, rows = 2), Place(col = 0, row = 2, cols = 4, rows = 2)),
            full.stretchedEdge(1, TileEdge.TOP, 2, GridKind.DETAIL).map { it.gridPlace },
        )
    }

    @Test
    fun stretchBackToTheOriginalSizeReturnsNeighbours() {
        assertEquals(row, row.stretchedEdge(0, TileEdge.BOTTOM, 1, GridKind.DETAIL))
    }

    @Test
    fun edgeMovesOnlyItselfAndKeepsTheOppositeEdge() {
        val single = listOf(widget(1, 1, 2, 1))
        assertEquals(Place(col = 0, row = 1, cols = 3, rows = 1), single.stretchedEdge(0, TileEdge.LEFT, 0, GridKind.DETAIL)[0].gridPlace)
        assertEquals(Place(col = 1, row = 0, cols = 2, rows = 2), single.stretchedEdge(0, TileEdge.TOP, 0, GridKind.DETAIL)[0].gridPlace)
        assertEquals(Place(col = 1, row = 1, cols = 3, rows = 1), single.stretchedEdge(0, TileEdge.RIGHT, 3, GridKind.DETAIL)[0].gridPlace)
        assertEquals(Place(col = 1, row = 1, cols = 2, rows = 3), single.stretchedEdge(0, TileEdge.BOTTOM, 3, GridKind.DETAIL)[0].gridPlace)
    }

    @Test
    fun edgeDraggedPastTheOppositeEdgeStopsAtOneCell() {
        val single = listOf(widget(1, 1, 2, 2))
        assertEquals(Place(col = 2, row = 1, cols = 1, rows = 2), single.stretchedEdge(0, TileEdge.LEFT, 3, GridKind.DETAIL)[0].gridPlace)
        assertEquals(Place(col = 1, row = 1, cols = 2, rows = 1), single.stretchedEdge(0, TileEdge.BOTTOM, 0, GridKind.DETAIL)[0].gridPlace)
    }

    @Test
    fun stretchLeftPushesTheWidgetOnTheLeftFurtherLeft() {
        val pair = listOf(widget(2, 0, 1, 1), widget(1, 0, 1, 1))
        assertEquals(
            listOf(Place(col = 1, row = 0, cols = 2, rows = 1), Place(col = 0, row = 0, cols = 1, rows = 1)),
            pair.stretchedEdge(0, TileEdge.LEFT, 1, GridKind.ROW).map { it.gridPlace },
        )
    }

    private fun List<Widget>.stretchable(index: Int, kind: GridKind) = TileEdge.entries.filter { canStretch(index, it, kind) }

    @Test
    fun aCellInTheCornerStretchesOnlyAwayFromTheWalls() {
        val corner = listOf(widget(0, 3, 1, 1), widget(0, 0, 2, 2))
        assertEquals(listOf(TileEdge.TOP, TileEdge.RIGHT), corner.stretchable(0, GridKind.DETAIL))
    }

    @Test
    fun anEdgeAgainstTheWallStillShrinksALargerWidget() {
        val corner = listOf(widget(0, 2, 2, 2))
        assertEquals(TileEdge.entries, corner.stretchable(0, GridKind.DETAIL))
    }

    @Test
    fun aSingleRowStretchesOnlySideways() {
        assertEquals(listOf(TileEdge.RIGHT), listOf(widget(0, 0, 1, 1)).stretchable(0, GridKind.ROW))
    }

    @Test
    fun aFullRowOfSmallestTilesStretchesByPushingOut() {
        val full = (0 until GRID_COLUMNS).map { widget(it, 0, 1, 1) }
        assertEquals(listOf(TileEdge.RIGHT), full.stretchable(0, GridKind.ROW))
        assertEquals(listOf(TileEdge.LEFT), full.stretchable(GRID_COLUMNS - 1, GridKind.ROW))
    }

    @Test
    fun widgetsOutsideTheGridAreNotRendered() {
        val stray = widget(0, 1, 4, 1)
        assertEquals(listOf(window), (row + stray).fitting(GridKind.ROW))
        assertEquals(row + stray, (row + stray).fitting(GridKind.DETAIL))
    }

    private fun List<Widget>.collapsedOver(kind: GridKind, vararg hidden: Widget) = collapsed(kind, (this + hidden).map { it.gridPlace })

    @Test
    fun packedGridStaysTheSameList() {
        val packed = listOf(widget(0, 0, 2, 1), widget(2, 0, 2, 2))
        assertSame(packed, packed.collapsedOver(GridKind.DETAIL))
    }

    @Test
    fun hiddenTileOnTheLeftKeepsItsNeighbourInItsColumn() {
        val note = widget(0, 0, 3, 2)
        val photo = widget(0, 2, 1, 2)
        val cpu = widget(1, 2, 2, 1)
        assertEquals(listOf(note.gridPlace, cpu.gridPlace), listOf(note, cpu).collapsedOver(GridKind.DETAIL, photo).map { it.gridPlace })
    }

    @Test
    fun tileUnderAHiddenOneRisesIntoItsPlace() {
        val hidden = widget(0, 0, 2, 1)
        val below = widget(0, 1, 1, 1)
        assertEquals(listOf(Place(col = 0, row = 0, cols = 1, rows = 1)), listOf(below).collapsedOver(GridKind.DETAIL, hidden).map { it.gridPlace })
    }

    @Test
    fun hiddenTileInTheRowLetsTheRestSlideLeft() {
        val hidden = widget(0, 0, 2, 1)
        val cpu = widget(2, 0, 1, 1)
        assertEquals(listOf(Place(col = 0, row = 0, cols = 1, rows = 1)), listOf(cpu).collapsedOver(GridKind.ROW, hidden).map { it.gridPlace })
    }

    @Test
    fun widgetsThatDoNotFitTheGridAreDroppedAsAViewerDropsThem() {
        val fitted = listOf(media, window, widget(0, 1, 4, 1)).fittedInto(GridKind.ROW)
        assertEquals(listOf(window), fitted)
    }

    @Test
    fun movingAWidgetChangesOnlyItsCells() {
        val unknown = okio.ByteString.of(1, 2)
        val tagged = media.copy(label = "m", place = media.place!!.copy(unknownFields = unknown))
        val moved = tagged.withGridPlace(Place(col = 1, row = 2, cols = 3, rows = 1))
        assertEquals(tagged.copy(place = WirePlace(col = 1, row = 2, cols = 3, rows = 1, unknownFields = unknown)), moved)
        assertEquals(WirePlace(col = 1, row = 2, cols = 3, rows = 1), Widget().withGridPlace(Place(col = 1, row = 2, cols = 3, rows = 1)).place)
    }

    @Test
    fun aWidgetWithoutAPlaceIsNotFitted() {
        assertEquals(listOf(window), listOf(Widget(media = MediaTile()), window).fittedInto(GridKind.ROW))
    }

    @Test
    fun carryingOntoWidgetsSendsThemBackToTheSourceGrid() {
        val detail = listOf(widget(0, 0, 1, 1), widget(0, 1, 4, 1))
        val top = listOf(widget(0, 0, 1, 1), widget(1, 0, 2, 1))
        val result = detail.carriedAcross(1, top, Place(col = 0, row = 0, cols = 4, rows = 1), GridKind.DETAIL, GridKind.ROW)
        assertEquals(listOf(Place(col = 0, row = 0, cols = 4, rows = 1)), result?.target?.map { it.gridPlace })
        assertEquals(
            listOf(Place(col = 0, row = 0, cols = 1, rows = 1), Place(col = 1, row = 0, cols = 1, rows = 1), Place(col = 2, row = 0, cols = 2, rows = 1)),
            result?.source?.map { it.gridPlace },
        )
    }

    @Test
    fun carryingIsRefusedWhenDisplacedWidgetsHaveNoRoom() {
        val top = listOf(widget(0, 0, 4, 1))
        val detail = listOf(widget(0, 0, 2, 2))
        assertNull(top.carriedAcross(0, detail, Place(col = 0, row = 0, cols = 4, rows = 1), GridKind.ROW, GridKind.DETAIL))
    }
}
