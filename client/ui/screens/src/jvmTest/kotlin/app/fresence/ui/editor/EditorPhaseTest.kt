package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.tile.WidgetKind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EditorPhaseTest {
    private val source = DragSource.Placed(GridKind.ROW, "a")
    private val hold = SheetHold(stop = SheetStop.Open, anchors = SheetAnchors(1000f, 400f, peekMin = 160f, collapsed = 48f), peek = 12f, pan = 30f)
    private val at = Offset(10f, 20f)
    private val target = Target(GridKind.ROW, 1 to 0, null)

    private fun pressing() = EditorPhase.Idle.on(PhaseEvent.Down(source, at, hold))

    private fun carrying() = pressing().on(PhaseEvent.LongPress)

    private fun carryingAt(): EditorPhase.Carrying = carrying() as EditorPhase.Carrying

    @Test
    fun aPressStartsPressingWithTheSheetHeldAsItWas() {
        val phase = pressing() as EditorPhase.Pressing
        assertSame(source, phase.source)
        assertSame(hold, phase.held)
        assertEquals(at, phase.at)
    }

    @Test
    fun aLongPressOrADragStartTurnsAPressIntoACarryAndNothingElseDoes() {
        assertTrue(pressing().on(PhaseEvent.LongPress) is EditorPhase.Carrying)
        assertTrue(pressing().on(PhaseEvent.DragStart) is EditorPhase.Carrying)
        assertEquals(EditorPhase.Idle, EditorPhase.Idle.on(PhaseEvent.LongPress))
        val resizing = EditorPhase.Idle.on(PhaseEvent.ResizeStart("a", TileEdge.RIGHT, hold))
        assertSame(resizing, resizing.on(PhaseEvent.DragStart))
    }

    @Test
    fun aSecondPressWhileBusyChangesNothing() {
        val busy = carrying()
        assertSame(busy, busy.on(PhaseEvent.Down(source, at, SheetHold(null, hold.anchors, 0f, 0f))))
    }

    @Test
    fun moveAndOverUpdateThePointerAndTheTargetAndKeepTheHold() {
        val moved = carrying().on(PhaseEvent.Move(Offset(5f, 6f))).on(PhaseEvent.Over(target)) as EditorPhase.Carrying
        assertEquals(Offset(5f, 6f), moved.pointer)
        assertSame(target, moved.target)
        assertSame(hold, moved.held)
    }

    @Test
    fun aPlacedTileCarriedToAnotherGridStaysAcrossUntilItIsReleased() {
        val crossed = carrying().on(PhaseEvent.Crossed)
            .on(PhaseEvent.Move(Offset(5f, 6f)))
            .on(PhaseEvent.Over(target))
            .on(PhaseEvent.NearSheet(300f)) as EditorPhase.Carrying
        assertTrue(crossed.across)
        assertEquals(EditorPhase.Idle, crossed.on(PhaseEvent.Up))
    }

    @Test
    fun onlyACarriedPlacedTileCrossesToAnotherGrid() {
        assertTrue(pressing().on(PhaseEvent.Crossed) is EditorPhase.Pressing)
        val catalog = DragSource.Catalog(Addition(WidgetKind.TEXT, null, null, open = false), TileVariant(null, GridSize(2, 1)), "c")
        val lifted = EditorPhase.Idle.on(PhaseEvent.Down(catalog, at, hold)).on(PhaseEvent.LongPress).on(PhaseEvent.Crossed) as EditorPhase.Carrying
        assertFalse(lifted.across)
    }

    @Test
    fun theSheetMovesOnceOnTheFirstNearSheetAndStaysThere() {
        val first = carrying().on(PhaseEvent.NearSheet(300f)) as EditorPhase.Carrying
        assertEquals(300f, first.held.height)
        assertEquals(hold.peek, first.held.peek)
        assertEquals(hold.pan, first.held.pan)
        val second = first.on(PhaseEvent.NearSheet(200f)) as EditorPhase.Carrying
        assertSame(first.held, second.held)
    }

    @Test
    fun upEndsAPressAndACarryAndLeavesAResizeToItsEnd() {
        assertEquals(EditorPhase.Idle, pressing().on(PhaseEvent.Up))
        assertEquals(EditorPhase.Idle, carrying().on(PhaseEvent.Up))
        val resizing = EditorPhase.Idle.on(PhaseEvent.ResizeStart("a", TileEdge.RIGHT, hold))
        assertSame(resizing, resizing.on(PhaseEvent.Up))
        assertEquals(EditorPhase.Idle, resizing.on(PhaseEvent.ResizeEnd))
    }

    @Test
    fun cancelEndsEveryPhase() {
        listOf(EditorPhase.Idle, pressing(), carrying(), EditorPhase.Idle.on(PhaseEvent.ResizeStart("a", TileEdge.RIGHT, hold))).forEach {
            assertEquals(EditorPhase.Idle, it.on(PhaseEvent.Cancel))
        }
    }

    @Test
    fun idleHoldsNothingAndEveryOtherPhaseHoldsTheSheet() {
        assertEquals(null, EditorPhase.Idle.hold)
        assertSame(hold, pressing().hold)
        assertSame(hold, carryingAt().hold)
        assertSame(hold, EditorPhase.Idle.on(PhaseEvent.ResizeStart("a", TileEdge.RIGHT, hold)).hold)
    }

    @Test
    fun anySequenceEndsIdleAfterCancelAndOnlyTheFirstNearSheetMovesTheHold() {
        val random = Random(7)
        repeat(300) { run ->
            var phase: EditorPhase = EditorPhase.Idle
            var lowered = 0
            var last: SheetHold? = null
            repeat(40) {
                val event = when (random.nextInt(10)) {
                    0 -> PhaseEvent.Down(source, at, hold)
                    1 -> PhaseEvent.LongPress
                    2 -> PhaseEvent.DragStart
                    3 -> PhaseEvent.Move(Offset(random.nextFloat(), random.nextFloat()))
                    4 -> PhaseEvent.Over(target)
                    5 -> PhaseEvent.NearSheet(random.nextFloat() * 500f)
                    6 -> PhaseEvent.Up
                    7 -> PhaseEvent.ResizeStart("a", TileEdge.RIGHT, hold)
                    8 -> PhaseEvent.ResizeEnd
                    else -> PhaseEvent.Crossed
                }
                phase = phase.on(event)
                val now = phase.hold
                if (now == null) {
                    lowered = 0
                } else if (last != null && now !== last && now.height != last!!.height) {
                    lowered++
                    assertEquals(1, lowered, "run $run: the sheet moved twice in one gesture")
                }
                last = now
            }
            assertEquals(EditorPhase.Idle, phase.on(PhaseEvent.Cancel))
        }
    }
}
