package app.fresence.ui.editor

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerId
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.overlaps
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.withGridPlace
import app.fresence.ui.factory.TileDrop
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.textTile
import app.fresence.uikit.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogDropTest {
    private val offered = clockTile(cols = 2, rows = 1)
    private val silent = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
    }
    private val haptics = Haptics(null, silent)
    private val grid = Rect(0f, 0f, 400f, 400f)
    private var replan: () -> DropPlan? = { error("a fresh plan is committed as stored") }
    private val host = object : DragHost {
        override val gridFrames = mutableStateMapOf<GridKind, GridFrame>()

        override fun resting() = SheetHold(null, SheetAnchors(0f, 0f, 0f, 0f), 0f, 0f)

        override fun sheetTop(): Float? = null

        override fun overGallery(at: Offset) = false

        override fun holdEnded(held: SheetHold, how: HoldEnd) {
            ended = how
        }

        override fun replan(source: DragSource, target: Target, lifted: CarryFlight?) = this@CatalogDropTest.replan()
    }
    private val drag = EditorDrag(EditorSelection(GridKind.DETAIL) {}, CoroutineScope(Job()), host)
    private val base = WireLayout()
    private var refuse = false
    private var dropped: TileDrop? = null
    private var ended: HoldEnd? = null
    private var held: Offset? = null
    private val lift = drag.lift(haptics)

    init {
        drag.gridFrames[GridKind.DETAIL] = GridFrame(laid = grid, visible = VisibleBounds(grid))
    }

    private fun planFor(place: Place) = if (refuse) null else DropPlan(GridKind.DETAIL, place, base, base, emptyList(), offered.id, null, emptyList())

    private fun lifted(at: Offset = Offset(50f, 500f), tile: WireWidget = offered) {
        lift.start(tile, ValueShape.TEXT, { Rect(0f, 480f, 100f, 520f) }, at, PointerId(0)) { dropped = it }
    }

    private fun holdOver(place: Place, at: Offset, plan: DropPlan? = planFor(place), made: WireLayout = base) {
        moveTo(at)
        drag.over(GridKind.DETAIL, place, plan, made)
    }

    private fun moveTo(at: Offset) {
        held = at
        drag.moveLift(at)
    }

    private fun release(): TileDrop? {
        dropped = null
        drag.release(held, base, haptics) {}
        return dropped
    }

    @Test
    fun aTileReleasedOverACellItAcceptsIsDroppedOnThatCellAndLeavesTheOverlay() {
        lifted()
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        val drop = assertNotNull(release())
        assertEquals(Triple(GridKind.DETAIL, 1, 2), Triple(drop.grid, drop.col, drop.row))
        assertIs<EditorPhase.Idle>(drag.phase)
        assertNull(drag.fetch)
    }

    @Test
    fun theDropCarriesTheIdOfTheLiftedSlotSoTheCommittedTileKeepsIt() {
        lifted()
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        assertEquals(offered.id, assertNotNull(release()).id)
    }

    @Test
    fun aTileReleasedOverACellItRefusesGoesBackToTheCatalogAndDropsNothing() {
        refuse = true
        lifted()
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        assertNull(release())
        assertTrue(drag.flights.single().returning)
        assertIs<EditorPhase.Idle>(drag.phase)
    }

    @Test
    fun aTileReleasedOutsideTheCardDropsNothingAndGoesBackToTheCatalog() {
        lifted()
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        moveTo(Offset(10f, 500f))
        assertNull(release())
        assertTrue(drag.flights.single().returning)
    }

    @Test
    fun aCopyFlyingBackFromOutsideTheCardClaimsItsPlaceInTheGallery() {
        lifted()
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        moveTo(Offset(390f, 700f))
        release()
        assertTrue(lift.held(offered.id))
        assertEquals(false, lift.onCard(offered.id), "a new tile stays in the place the copy flies back to")
    }

    @Test
    fun aTileLiftedWhileAnotherFliesHomeLeavesTheOtherPlaceEmpty() {
        lifted()
        release()
        val second = offered.copy(id = "second")
        lifted(tile = second)
        assertTrue(lift.held(offered.id), "the first place is full under its own copy")
        assertEquals(false, lift.onCard(offered.id))
        assertTrue(lift.held(second.id))
        release()
        assertEquals(listOf(true, true), listOf(offered.id, second.id).map(lift.held))
        assertEquals(listOf(false, false), listOf(offered.id, second.id).map { lift.onCard(it) })
    }

    @Test
    fun aSystemCancelOrABackSendsTheLiftedTileBackAndTheReleaseAfterItDropsNothing() {
        lifted()
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        drag.cancel(held, base, haptics)
        assertTrue(drag.flights.single().returning)
        assertNull(release())
        assertTrue(drag.flights.single().returning)
        assertIs<EditorPhase.Idle>(drag.phase)
    }

    @Test
    fun aSheetLoweredByAMoveComesBackWhenTheSystemCancelsIt() {
        drag.move(offered.id, GridKind.DETAIL, PointerId(0)) {}
        drag.step(PhaseEvent.NearSheet(0f))
        assertEquals(false, drag.end(offered.id, released = false))
        assertEquals(HoldEnd.Restored, ended)
    }

    @Test
    fun aSecondTileLiftedRightAfterADropIsLiftedAndLandsToo() {
        lifted()
        holdOver(Place(col = 1, row = 0, cols = 2, rows = 1), Offset(150f, 50f))
        assertNotNull(release())
        lifted()
        assertTrue(drag.lifting)
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        assertEquals(2, assertNotNull(release()).row)
    }

    @Test
    fun aPlanDrawnOnALayoutThatChangedSinceIsBuiltAgainOnRelease() {
        lifted()
        replan = { null }
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f), made = WireLayout(detail = listOf(Clock1.at(col = 1, row = 2))))
        assertNull(release())
        assertTrue(drag.flights.single().returning)
    }

    private fun editing(layout: WireLayout, onEdit: (EditorEdit) -> Unit) = CardEditing(
        shown = layout,
        commands = emptyList(),
        chessUser = "",
        kind = GridKind.DETAIL,
        selection = EditorSelection(GridKind.DETAIL) {},
        onEdit = onEdit,
        device = { null },
    )

    private fun dropOn(layout: WireLayout, col: Int, row: Int): WireLayout {
        var result = layout
        val editing = editing(layout) { edit -> if (edit is EditorEdit.Tiles) result = edit.after }
        val variant = TileVariant(null, GridSize(2, 1))
        editing.offerAt(Addition(WidgetKind.TEXT, null, null, open = false), variant, TileDrop(GridKind.DETAIL, col, row))
        return result
    }

    @Test
    fun aTileDroppedOnAnEmptyCellLandsWithItsTopLeftOnThatCell() {
        val after = dropOn(WireLayout(), col = 1, row = 2)
        assertEquals(listOf(1 to 2), after.detail.map { it.gridPlace.col to it.gridPlace.row })
        assertEquals(emptyList(), after.row)
    }

    private val step = 100f
    private val cell = 92f

    private fun cellOf(finger: Offset) = offered.gridPlace.carriedTo(finger, rows = 5, step = step, cell = cell)

    @Test
    fun aFingerOverATileSizedSpotOfACellHoldsTheTileOnThatCell() {
        val centre = Offset(step + (step * 2 - (step - cell)) / 2f, step * 2 + (step - (step - cell)) / 2f)
        for (slack in listOf(Offset.Zero, Offset(step * 0.3f, step * 0.3f), Offset(-step * 0.3f, -step * 0.3f))) {
            val held = cellOf(centre + slack)
            assertEquals(1 to 2, held.place.col to held.place.row, "slack $slack")
        }
        assertEquals(Offset(step, step * 2), cellOf(centre).topLeft)
    }

    @Test
    fun aFingerOutsideTheCardKeepsTheTileOnTheNearestCellInsideIt() {
        assertEquals(0 to 0, cellOf(Offset(-500f, -500f)).place.let { it.col to it.row })
        val far = cellOf(Offset(5000f, 5000f)).place
        assertEquals(GRID_COLUMNS - offered.gridPlace.cols to 4, far.col to far.row)
    }

    @Test
    fun aTileDraggedToTheCellUnderTheFingerLandsInTheLayoutOnThatCell() {
        val finger = Offset(196f, 246f)
        lifted()
        holdOver(cellOf(finger).place, finger)
        val drop = assertNotNull(release())
        val after = dropOn(WireLayout(), drop.col, drop.row)
        assertEquals(listOf(1 to 2), after.detail.map { it.gridPlace.col to it.gridPlace.row })
        assertEquals(emptyList(), after.row)
    }

    @Test
    fun theDropOutlineMarksTheCellTheTileLandsOnEvenWhenItPushesAnotherAside() {
        for (layout in listOf(WireLayout(), WireLayout(detail = listOf(Clock1.at(col = 1, row = 2))))) {
            val outline = editing(layout) {}.planAt(textTile("t", "", place(0, 0, 2, 1)), ValueShape.TEXT, GridKind.DETAIL, col = 1, row = 2)?.lands
            val landed = dropOn(layout, col = 1, row = 2).detail.map { it.gridPlace }.first { it.col == 1 && it.row == 2 && it.cols == 2 }
            assertEquals(landed, outline, "layout ${layout.detail.map { it.gridPlace }}")
        }
    }

    @Test
    fun aReleasedTileStaysInTheOverlayUntilItArrivesOnItsCell() {
        drag.cellPx = cell
        drag.gapPx = step - cell
        lifted()
        val fetch = assertNotNull(drag.fetch)
        val finger = Offset(154f, 254f)
        assertEquals(Offset(finger.x - fetch.span(2) / 2f, finger.y - fetch.span(1) / 2f), fetch.topLeft(finger))
        val place = Place(col = 1, row = 2, cols = 2, rows = 1)
        val plan = assertNotNull(editing(base) {}.planAt(offered, ValueShape.TEXT, GridKind.DETAIL, col = 1, row = 2))
        holdOver(place, finger, plan)
        assertNotNull(release())
        val landing = drag.flights.single()
        assertEquals(fetch, landing)
        assertEquals(GridKind.DETAIL to offered.id, landing.landing?.slot)
    }

    @Test
    fun aReleaseBeforeTheLiftSettlesStartsTheFlightWhereTheTileIsDrawn() {
        drag.cellPx = 90f
        drag.gapPx = 10f
        lifted()
        val fetch = assertNotNull(drag.fetch)
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f), planned(offered.id))
        fetch.flight.follow(0.4f)
        val drawn = fetch.rect()
        val shadow = fetch.raised
        assertNotNull(release())
        assertEquals(drawn, fetch.rect())
        assertEquals(shadow, fetch.raised)
        assertEquals(1f, fetch.offerShown)
    }

    @Test
    fun theGalleryLookStaysFullHoweverFarTheFlightIsWhileThereIsNoCardTileToFadeInto() {
        lifted()
        val fetch = assertNotNull(drag.fetch)
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f), planned(offered.id))
        assertNotNull(release())
        for (left in listOf(0.5f, 0.01f)) {
            fetch.flight.follow(left)
            assertEquals(1f, fetch.offerShown)
        }
    }

    @Test
    fun aDropOnATileOfTheSameKindFliesToTheTileThatKeepsItsId() {
        lifted()
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f), planned("kept"))
        assertNotNull(release())
        assertEquals(GridKind.DETAIL to "kept", drag.flights.single().landing?.slot)
    }

    private fun planned(id: String): DropPlan {
        val place = Place(col = 1, row = 2, cols = 2, rows = 1)
        val layout = WireLayout(detail = listOf(offered.copy(id = id).withGridPlace(place)))
        return DropPlan(GridKind.DETAIL, place, layout, layout, emptyList(), id, null, emptyList())
    }

    @Test
    fun aReturningTileFliesBackToWhereItsThumbnailIsNow() {
        var thumbnail = Rect(0f, 480f, 100f, 520f)
        lift.start(offered, ValueShape.TEXT, { thumbnail }, Offset(25f, 500f), PointerId(0)) { dropped = it }
        val fetch = assertNotNull(drag.fetch)
        assertEquals(Offset(0.25f, 0.5f), fetch.grab)
        drag.cancel(held, base, haptics)
        thumbnail = Rect(0f, 300f, 100f, 340f)
        assertEquals(thumbnail, fetch.rect())
        assertTrue(fetch.returning)
    }

    @Test
    fun aSecondThumbnailHeldDuringALiftDoesNotTakeTheCarryOver() {
        lifted()
        lifted(Offset(250f, 500f), clockTile(cols = 1, rows = 1).copy(id = "other"))
        holdOver(Place(col = 1, row = 2, cols = 2, rows = 1), Offset(150f, 250f))
        assertEquals(offered.id, assertNotNull(release()).id)
    }

    @Test
    fun aTileDroppedOnATakenCellMovesThatTileAsideAndLandsOnTheCell() {
        val after = dropOn(WireLayout(detail = listOf(Clock1.at(col = 1, row = 2))), col = 1, row = 2)
        val places = after.detail.map { it.gridPlace }
        assertEquals(2, places.size, "the drop did not add the tile: $places")
        assertTrue(places.any { it.col == 1 && it.row == 2 && it.cols == 2 }, "the dropped tile is not on the held cell: $places")
        assertTrue(!places[0].overlaps(places[1]), "the tiles overlap: $places")
    }
}
