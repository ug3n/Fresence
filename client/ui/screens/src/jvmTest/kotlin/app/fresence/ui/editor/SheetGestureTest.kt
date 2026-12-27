package app.fresence.ui.editor

import androidx.compose.foundation.gestures.snapTo
import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val AREA = 1000f
private const val COLLAPSED = 48f
private const val PEEK_MIN = 160f
private const val FLING_SPEED = 500f
private const val LIST_MAX = 2000f
private const val SLACK = 0.01f
private const val SEED = 20261217
private const val TRACE_STEPS = 3000
private const val FRAME_NANOS = 16_000_000L

private class StepClock : MonotonicFrameClock {
    private var now = 0L
    var onFrame: () -> Unit = {}

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
        now += FRAME_NANOS
        return onFrame(now).also { this.onFrame() }
    }
}

private class Moved(val sheet: Float, val list: Float, val left: Float)

private class SheetRig(gridsHeight: Float, listScroll: Float = 0f) {
    val anchors = SheetAnchors(AREA, gridsHeight, PEEK_MIN, COLLAPSED)
    val clock = StepClock()
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined + clock)
    val state = EditorSheetState(SheetCarry(scope), scope).apply { place(anchors) }
    var list = listScroll
        private set

    val height: Float get() = state.height(anchors)

    val collapsed: Boolean get() = height <= anchors.collapsed + 1f

    val atStop: Boolean get() = SheetStop.entries.any { abs(anchors.height(it) - height) < SLACK }

    val atBound: Boolean get() = height <= anchors.collapsed + SLACK || height >= anchors.tall - SLACK

    val listAtBound: Boolean get() = list <= 0f || list >= LIST_MAX

    fun goTo(stop: SheetStop) = runBlocking { state.anchored.snapTo(stop) }

    fun dragHandle(steps: List<Float>, velocity: Float): Boolean {
        state.grab(collapsed)
        steps.forEach { state.drag(it) }
        return state.letGo(velocity, FLING_SPEED, COLLAPSED)
    }

    fun dragList(dy: Float): Moved {
        state.listDragged = true
        val pre = state.preScroll(dy)
        val rest = (dy - pre).let { if (abs(it) < SLACK) 0f else it }
        val next = (list - rest).coerceIn(0f, LIST_MAX)
        val used = list - next
        list = next
        val post = state.postScroll(rest - used)
        return Moved(sheet = pre + post, list = used, left = dy - pre - used - post)
    }

    fun swipeList(steps: List<Float>, velocity: Float): Boolean {
        state.grab(collapsed && list <= 0f)
        steps.forEach { dragList(it) }
        return state.endListPull(velocity, FLING_SPEED, COLLAPSED, listAtTop = list <= 0f).also { closed -> if (!closed) flingList(velocity) }
    }

    fun flingList(velocity: Float) {
        if (state.preFling(velocity, FLING_SPEED) == 0f) state.postFling(velocity, FLING_SPEED)
    }
}

class SheetGestureTest {
    private fun collapsedRig() = SheetRig(gridsHeight = 980f).apply { goTo(SheetStop.Collapsed) }

    private fun scrolledRig() = SheetRig(gridsHeight = 980f, listScroll = 300f)

    @Test
    fun theSheetNeverTakesMoreThanItIsOffered() {
        val rig = SheetRig(gridsHeight = 700f).apply { state.listDragged = true }
        val random = Random(SEED)
        repeat(TRACE_STEPS) {
            val up = -random.nextFloat() * 10f
            val takenUp = rig.state.preScroll(up)
            assertTrue(takenUp in up..0f, "step $it: offered $up, took $takenUp")
            val down = random.nextFloat() * 10f
            val takenDown = rig.state.postScroll(down)
            assertTrue(takenDown in 0f..down, "step $it: offered $down, took $takenDown")
        }
    }

    @Test
    fun aScrollNoFingerDragsLeavesTheSheetAtItsStop() {
        val rig = SheetRig(gridsHeight = 980f)
        assertEquals(0f, rig.state.preScroll(-17f))
        assertEquals(0f, rig.state.postScroll(17f))
        assertEquals(rig.anchors.open, rig.height)
        assertFalse(rig.state.moving)
    }

    @Test
    fun aSlowDragOfTheCollapsedHandleDownPastHalfItsHeightDismissesTheSheet() {
        val rig = collapsedRig()
        assertTrue(rig.collapsed, "the sheet is at ${rig.height}, not collapsed")
        assertTrue(rig.dragHandle(listOf(10f, 10f, 10f), velocity = 0f))
    }

    @Test
    fun aFastFlickOfTheCollapsedHandleDownDismissesTheSheetWithoutMovingIt() {
        val rig = collapsedRig()
        assertTrue(rig.dragHandle(listOf(2f), velocity = FLING_SPEED + 1f))
        assertEquals(rig.anchors.collapsed, rig.height)
    }

    @Test
    fun aShortSlowDragOfTheCollapsedHandleKeepsTheSheetCollapsed() {
        val rig = collapsedRig()
        assertFalse(rig.dragHandle(listOf(COLLAPSED / 2f), velocity = 0f))
        assertEquals(rig.anchors.collapsed, rig.height)
    }

    @Test
    fun aDragOfTheCollapsedHandleCountsOnlyWhatTheSheetCouldNotFollowDown() {
        val rig = collapsedRig()
        assertFalse(rig.dragHandle(listOf(-100f, 100f), velocity = 0f))
        assertTrue(rig.dragHandle(listOf(-100f, 130f), velocity = 0f))
    }

    @Test
    fun aHandleDragFromAnOpenSheetNeverDismissesHoweverFastOrFar() {
        val rig = SheetRig(gridsHeight = 980f)
        assertFalse(rig.dragHandle(listOf(10f), velocity = 5000f))
        rig.goTo(SheetStop.Tall)
        assertFalse(rig.dragHandle(listOf(1000f), velocity = 0f))
    }

    @Test
    fun aSlowReleaseBetweenStopsSettlesAtTheNearestStop() {
        val rig = SheetRig(gridsHeight = 980f)
        rig.dragHandle(listOf(-100f), velocity = 0f)
        assertEquals(rig.anchors.open, rig.height)
        rig.dragHandle(listOf(-400f), velocity = 0f)
        assertEquals(rig.anchors.tall, rig.height)
    }

    @Test
    fun aFastReleaseGoesOnToTheNextStopInItsDirection() {
        val rig = SheetRig(gridsHeight = 980f)
        rig.dragHandle(listOf(-20f), velocity = -FLING_SPEED - 1f)
        assertEquals(rig.anchors.tall, rig.height)
        rig.dragHandle(listOf(20f), velocity = FLING_SPEED + 1f)
        assertEquals(rig.anchors.open, rig.height)
    }

    @Test
    fun aReleaseMovesTheSheetOneWayToItsStopWithoutPassingIt() {
        listOf(500f, 2000f, 6000f, 20_000f).forEach { velocity ->
            listOf(SheetStop.Open, SheetStop.Tall).forEach { from ->
                val rig = SheetRig(gridsHeight = 980f).apply { goTo(from) }
                val heights = mutableListOf<Float>()
                rig.clock.onFrame = { heights += rig.height }
                rig.dragHandle(listOf(24f, 24f, 24f, 24f), velocity)
                val rest = rig.height
                assertTrue(rig.atStop, "a release at $velocity from $from rested at $rest")
                assertTrue(heights.isNotEmpty(), "a release at $velocity from $from did not animate")
                heights.zipWithNext().forEach { (a, b) ->
                    assertTrue(b <= a + SLACK, "a release at $velocity from $from went back up from $a to $b on the way to $rest: $heights")
                }
            }
        }
    }

    @Test
    fun aSheetLoweredForACarryStaysThereAndAShortDragComesBackToIt() {
        val rig = SheetRig(gridsHeight = 980f).apply { goTo(SheetStop.Tall) }
        val lowered = 450f
        rig.state.keepLowered(lowered)
        assertEquals(lowered, rig.height)
        rig.dragHandle(listOf(-10f), velocity = 0f)
        assertEquals(lowered, rig.height)
        rig.dragHandle(listOf(-200f), velocity = 0f)
        assertEquals(rig.anchors.tall, rig.height)
    }

    @Test
    fun aFingerDraggedUpOnTheListRaisesTheSheetToItsTallestHeightBeforeTheListMoves() {
        val rig = SheetRig(gridsHeight = 980f)
        var steps = 0
        while (rig.height < rig.anchors.tall && steps++ < 1000) {
            val moved = rig.dragList(-10f)
            if (rig.height < rig.anchors.tall) assertEquals(0f, moved.list, "the list moved under a sheet at ${rig.height}")
        }
        assertEquals(rig.anchors.tall, rig.height)
        assertEquals(-10f, rig.dragList(-10f).list)
    }

    @Test
    fun aFingerDraggedDownOnAScrolledListScrollsItToTheTopBeforeTheSheetSinks() {
        val rig = scrolledRig()
        repeat(29) { assertEquals(0f, rig.dragList(10f).sheet, "the sheet sank under a list at ${rig.list}") }
        assertEquals(10f, rig.dragList(10f).list)
        assertEquals(rig.anchors.open, rig.height)
        assertEquals(10f, rig.dragList(10f).sheet)
        assertEquals(rig.anchors.open - 10f, rig.height)
    }

    @Test
    fun aFlingOfTheListAloneLeavesTheSheetWhereItIs() {
        val rig = scrolledRig()
        rig.flingList(-1000f)
        assertEquals(rig.anchors.open, rig.height)
    }

    @Test
    fun aFlingAfterTheSheetFollowedTheFingerTakesTheSheetToTheNextStop() {
        val rig = scrolledRig()
        rig.dragList(-10f)
        rig.flingList(-1000f)
        assertEquals(rig.anchors.tall, rig.height)
    }

    @Test
    fun aDownwardFlingOnAListAtItsTopLowersTheSheetOneStopAndNeverPastCollapsed() {
        val rig = SheetRig(gridsHeight = 980f).apply { goTo(SheetStop.Tall) }
        rig.flingList(100_000f)
        assertEquals(rig.anchors.open, rig.height)
        rig.flingList(100_000f)
        rig.flingList(100_000f)
        assertEquals(rig.anchors.collapsed, rig.height)
    }

    @Test
    fun aSwipeDownOnTheListOfACollapsedSheetDismissesIt() {
        assertTrue(collapsedRig().swipeList(listOf(10f, 10f, 10f), velocity = 0f), "a slow pull past half the collapsed height")
        assertTrue(collapsedRig().swipeList(listOf(2f), velocity = FLING_SPEED + 1f), "a flick")
        assertFalse(collapsedRig().swipeList(listOf(COLLAPSED / 2f), velocity = 0f), "a short slow pull")
    }

    @Test
    fun aSwipeOnTheListDismissesNothingWhenItCameFromAnOpenSheetAScrolledListOrTurnedBack() {
        assertFalse(SheetRig(gridsHeight = 980f).swipeList(List(60) { 20f }, velocity = 5000f), "from an open sheet")
        val scrolled = SheetRig(gridsHeight = 980f, listScroll = 100f).apply { goTo(SheetStop.Collapsed) }
        assertFalse(scrolled.swipeList(List(20) { 20f }, velocity = 5000f), "from a scrolled list")
        assertFalse(collapsedRig().swipeList(listOf(40f, -200f), velocity = 0f), "a finger that went back up")
        assertFalse(collapsedRig().swipeList(listOf(-20f), velocity = -5000f), "a swipe up")
    }

    @Test
    fun seededTouchesEndEveryReleaseAtAStopAndGiveEveryDeltaToOneOwner() {
        val random = Random(SEED)
        listOf(980f, 700f, 400f).forEach { gridsHeight ->
            val rig = SheetRig(gridsHeight, listScroll = random.nextInt(0, 500).toFloat())
            val anchors = rig.anchors
            val seen = mutableSetOf<String>()
            repeat(TRACE_STEPS) { step ->
                val before = rig.height
                when (random.nextInt(4)) {
                    0 -> {
                        val steps = List(random.nextInt(1, 6)) { random.nextInt(-300, 300).toFloat() }
                        if (rig.dragHandle(steps, random.nextInt(-3000, 3000).toFloat())) {
                            assertTrue(before <= anchors.collapsed + 1f, "step $step dismissed from $before, above ${anchors.collapsed}")
                            seen += "dismissed"
                            rig.goTo(SheetStop.Open)
                        } else {
                            assertTrue(rig.atStop, "step $step: a handle release left the sheet at ${rig.height}")
                        }
                    }

                    1, 2 -> {
                        val dy = random.nextInt(-200, 200).toFloat()
                        val moved = rig.dragList(dy)
                        if (abs(moved.left) > SLACK) {
                            assertTrue(rig.atBound && rig.listAtBound, "step $step: ${moved.left} of $dy was nobody's, sheet ${rig.height}, list ${rig.list}")
                        }
                        if (moved.sheet != 0f && moved.list != 0f) {
                            assertTrue(rig.atBound || rig.listAtBound, "step $step: sheet ${moved.sheet} and list ${moved.list} moved together from $before")
                            seen += "both at a bound"
                        }
                    }

                    else -> rig.flingList(random.nextInt(-4000, 4000).toFloat())
                }
                assertTrue(rig.height in anchors.collapsed - SLACK..anchors.tall + SLACK, "step $step: the sheet is ${rig.height}, out of its stops")
            }
            assertTrue("dismissed" in seen && "both at a bound" in seen, "the trace of $gridsHeight played only $seen")
        }
    }
}
