package app.fresence.ui.room

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import app.fresence.card.media.SwipeFling
import app.fresence.card.tile.HoldClaims
import app.fresence.protocol.Key
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val ROOM_HEIGHT = 640
private const val FRAME_NANOS = 16_000_000L
private const val SETTLE_FRAMES = 120
private const val PULL_STEPS = 20
private const val FLICK_REACH = 0.15f
private const val PAST_HALF = 5
private const val OVERSHOOT_STEP = 40f
private const val OVERSHOOT_STEPS = 40
private const val PAGING_STEP = 0.25f

private class FrameClock : MonotonicFrameClock {
    private class Waiter(val onFrame: (Long) -> Any?, val continuation: CancellableContinuation<Any?>)

    private var waiting = mutableListOf<Waiter>()
    private var now = 0L

    @Suppress("UNCHECKED_CAST")
    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = suspendCancellableCoroutine { continuation ->
        waiting += Waiter(onFrame, continuation as CancellableContinuation<Any?>)
    }

    fun tick() {
        now += FRAME_NANOS
        val due = waiting
        waiting = mutableListOf()
        due.forEach { if (it.continuation.isActive) it.continuation.resume(it.onFrame(now)) }
    }
}

internal class SwipeRig(rooms: List<Key> = listOf("a", "b", "c")) {
    private val clock = FrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + clock)
    val swipe = RoomSwipe(scope, HoldClaims())
    val order = rooms
    var selected: Key = rooms.first()
        private set
    val selections = mutableListOf<Key>(rooms.first())
    val played = mutableListOf<Haptic>()
    private var ms = 0L

    init {
        swipe.haptics = Haptics(
            object : HapticEngine {
                override val deviceClass = HapticClass.RICH

                override fun play(haptic: Haptic): Boolean {
                    played += haptic
                    return false
                }

                override fun stop() = Unit
            },
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
            },
        ) {
            ms += 1_000
            ms
        }
        swipe.height = ROOM_HEIGHT
        swipe.flick = SwipeFling.value
        swipe.onSelect = { room ->
            selections += room
            show(order, room)
        }
        show(order, selected)
    }

    fun show(order: List<Key>, selected: Key) {
        this.selected = selected
        swipe.want(selected, order)
        swipe.sync(order, selected)
        Snapshot.sendApplyNotifications()
    }

    fun frames(count: Int = 1) = repeat(count) {
        Snapshot.sendApplyNotifications()
        clock.tick()
        Snapshot.sendApplyNotifications()
    }

    fun settle() {
        var left = SETTLE_FRAMES
        while (!swipe.settled && left-- > 0) frames()
        check(swipe.settled) { "the rooms did not settle in $SETTLE_FRAMES frames" }
    }

    fun scrollBy(dy: Float) {
        swipe.fingerDragged = true
        swipe.connection.onPostScroll(Offset.Zero, Offset(0f, dy), NestedScrollSource.UserInput)
    }

    fun touch(dy: Float, steps: Int, fingerSpeed: Float, stepFrames: Int = 1) {
        swipe.pressed(true)
        repeat(steps) {
            scrollBy(dy / steps)
            frames(stepFrames)
        }
        release(dy, fingerSpeed)
    }

    fun release(dy: Float, fingerSpeed: Float) {
        swipe.pressed(false)
        runBlocking { swipe.connection.onPreFling(Velocity(0f, fingerSpeed * if (dy > 0f) 1f else -1f)) }
        settle()
    }

    fun close() = scope.cancel()
}

class RoomSwipeStateTest {
    private val rigs = mutableListOf<SwipeRig>()

    private fun rig(rooms: List<Key> = listOf("a", "b", "c")) = SwipeRig(rooms).also { rigs += it }

    @AfterTest
    fun stop() = rigs.forEach { it.close() }

    @Test
    fun aPullDownOpensTheRoomAboveAndAPullUpTheRoomBelowPastHalfWayOrOnAFlickAtEveryLengthAndSpeed() {
        val wrong = mutableListOf<String>()
        val flick = SwipeFling.value
        for (down in listOf(true, false)) {
            for (tenths in 1..9) {
                for (stepMs in listOf(4L, 16L, 40L)) {
                    val rig = rig()
                    val pull = ROOM_HEIGHT * tenths / 10f * if (down) 1f else -1f
                    val speed = abs(pull) / (PULL_STEPS * stepMs / 1000f)
                    if (speed == flick) continue
                    rig.swipe.pressed(true)
                    repeat(PULL_STEPS) { rig.scrollBy(pull / PULL_STEPS) }
                    rig.release(pull, speed)
                    val flicked = speed > flick && tenths / 10f >= FLICK_REACH
                    val past = tenths > PAST_HALF || flicked
                    val expected = when {
                        !past -> "a"
                        down -> "c"
                        else -> "b"
                    }
                    val direction = if (down) "down" else "up"
                    if (rig.selected != expected) wrong += "$direction $tenths/10 at $stepMs ms a step selected ${rig.selected}, wanted $expected"
                }
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun aReversedPullNeverSelectsAndACompletedOneSelectsOnce() {
        val rig = rig()
        val pull = 400f
        val slow = 625f
        rig.touch(pull, steps = 40, fingerSpeed = slow)
        rig.touch(-pull / 2, steps = 40, fingerSpeed = slow / 2)
        rig.swipe.pressed(true)
        repeat(PULL_STEPS) { rig.scrollBy(pull / PULL_STEPS) }
        repeat(PULL_STEPS) { rig.scrollBy(-pull / PULL_STEPS) }
        rig.release(-pull, slow)
        assertEquals(listOf("a", "c"), rig.selections)
    }

    @Test
    fun aPressThatBringsACutCardIntoViewStillPullsTheRoom() {
        val rig = rig()
        rig.swipe.pressed(true)
        rig.swipe.connection.onPostScroll(Offset(0f, -80f), Offset.Zero, NestedScrollSource.UserInput)
        rig.swipe.connection.onPostScroll(Offset.Zero, Offset(0f, 80f), NestedScrollSource.UserInput)
        assertFalse(rig.swipe.dragging, "a scroll under a still finger counted as its drag")
        assertEquals(0f, rig.swipe.offset, 0f, "a scroll under a still finger pulled the room")
        rig.touch(500f, steps = PULL_STEPS, fingerSpeed = 625f)
        assertEquals(listOf("a", "c"), rig.selections)
    }

    @Test
    fun aRoomSwitchCaughtMidWayFollowsTheFingerBackToTheFirstRoom() {
        val rig = rig()
        rig.swipe.step(1)
        rig.frames(5)
        val caught = rig.swipe.position.value
        assertTrue(caught in 0.1f..0.9f, "mid-way: $caught")
        rig.swipe.pressed(true)
        rig.frames(1)
        assertEquals(caught, rig.swipe.position.value, 0.001f, "a finger down holds the rooms where they were")
        val back = (caught - 0.3f) - Math.round(caught)
        rig.swipe.pullTo(-back * ROOM_HEIGHT)
        rig.frames(1)
        assertEquals(caught - 0.3f, rig.swipe.position.value, 0.01f, "the rooms follow the finger from there")
        rig.swipe.pressed(false)
        rig.settle()
        assertEquals("a", rig.selected)
        assertEquals(listOf("a"), rig.selections)
    }

    @Test
    fun aSecondSwitchDuringTheFirstRestsTwoRoomsAway() {
        val rig = rig(listOf("a", "b", "c", "d"))
        rig.swipe.step(1)
        rig.frames(5)
        rig.swipe.step(1)
        rig.settle()
        assertEquals("c", rig.selected)
        assertEquals(listOf("a", "c"), rig.selections)
    }

    @Test
    fun aFastFlickShortOfHalfWayHeadsForTheNextRoomFromTheFirstFrameAfterTheUp() {
        val rig = rig()
        val travel = -ROOM_HEIGHT * 0.35f
        rig.swipe.pressed(true)
        repeat(6) { rig.scrollBy(travel / 6) }
        rig.swipe.pressed(false)
        runBlocking { rig.swipe.connection.onPreFling(Velocity(0f, travel / (6 * 0.008f))) }
        val released = rig.swipe.position.value
        rig.frames(2)
        assertTrue(rig.swipe.position.value > released, "the rooms go on from $released, now ${rig.swipe.position.value}")
        rig.settle()
        assertEquals("b", rig.selected)
        assertEquals(listOf("a", "b"), rig.selections)
    }

    @Test
    fun aSlowDragShortOfHalfWayStaysInTheRoom() {
        val rig = rig()
        rig.touch(-ROOM_HEIGHT * 0.45f, steps = 100, fingerSpeed = ROOM_HEIGHT * 0.45f / 1.6f)
        assertEquals("a", rig.selected)
        assertEquals(listOf("a"), rig.selections)
    }

    @Test
    fun aFlickThatBarelyMovedStaysInTheRoom() {
        val rig = rig()
        val travel = -ROOM_HEIGHT * 0.08f
        rig.swipe.pressed(true)
        repeat(4) { rig.scrollBy(travel / 4) }
        rig.release(travel, abs(travel) / 0.016f)
        assertEquals("a", rig.selected)
    }

    @Test
    fun aCommittedPullUpHidesTheFabUntilTheRoomsRestAndThenBringsItBack() {
        val rig = rig()
        val swipe = rig.swipe
        swipe.pressed(true)
        swipe.pullTo(-swipe.commit * 0.8f)
        rig.frames(1)
        assertEquals(0f, swipe.fabShown, 0f)
        swipe.pullTo(-swipe.commit * 1.2f)
        rig.frames(1)
        swipe.pressed(false)
        rig.frames(3)
        assertEquals("b", swipe.visible)
        assertTrue(swipe.landing)
        assertEquals(0f, swipe.fabShown, 0f)
        assertEquals(0f, swipe.pullDown, 0f)
        var moving = 0
        while (swipe.leg != 0f && moving++ < SETTLE_FRAMES) {
            assertEquals(0f, swipe.fabShown, 0f, "the FAB stays hidden while the rooms move, frame $moving")
            rig.frames(1)
        }
        rig.frames(2)
        assertTrue(swipe.fabShown in 0.01f..0.99f, "the FAB comes back at rest: ${swipe.fabShown}")
        rig.settle()
        rig.frames(SETTLE_FRAMES)
        assertEquals("b", rig.selected)
        assertEquals(1f, swipe.fabShown, 0f)
    }

    @Test
    fun theVisibleRoomFollowsThePullPastHalfWayWhileTheSelectionStaysUntilTheRelease() {
        val rig = rig()
        rig.show(rig.order, "b")
        rig.settle()
        val swipe = rig.swipe
        swipe.pressed(true)
        swipe.pullTo(swipe.commit * 1.2f)
        rig.frames(2)
        assertEquals("a", swipe.visible, "the header names the room past half way")
        assertEquals("b", rig.selected)
        swipe.pressed(false)
        rig.settle()
        assertEquals("a", rig.selected)
    }

    @Test
    fun aPullUpInTheLastRoomOpensTheFirst() {
        val rig = rig()
        rig.show(rig.order, "c")
        rig.settle()
        rig.touch(-ROOM_HEIGHT * 0.6f, steps = 40, fingerSpeed = 625f)
        assertEquals("a", rig.selected)
    }

    @Test
    fun aPullLongerThanARoomStopsAtTheNextRoomAndReleaseLandsOnIt() {
        val rig = rig()
        rig.swipe.pressed(true)
        repeat(OVERSHOOT_STEPS) { rig.scrollBy(OVERSHOOT_STEP) }
        rig.frames(1)
        assertEquals(1f, abs(rig.swipe.leg), 1e-4f, "the pull stops at the next room however far the finger goes")
        rig.release(OVERSHOOT_STEP, 625f)
        assertEquals("c", rig.selected)
    }

    @Test
    fun aSingleRoomDoesNotMoveWhateverThePull() {
        val rig = rig(listOf("a"))
        rig.swipe.pressed(true)
        repeat(PULL_STEPS) { rig.scrollBy(20f) }
        rig.frames(1)
        assertEquals(0f, rig.swipe.position.value, "the only room moves with the finger")
        assertTrue(!rig.swipe.hinting)
        rig.release(400f, 625f)
        assertEquals("a", rig.selected)
        assertEquals(emptyList(), rig.played)
    }

    @Test
    fun aPullTicksOnceWhenReleasingWouldSwitchAndAgainWhenItWouldNot() {
        val rig = rig()
        rig.swipe.pressed(true)
        repeat(PULL_STEPS) { rig.scrollBy(400f / PULL_STEPS) }
        assertEquals(listOf(Haptic.SWIPE_ARMED), rig.played)
        repeat(PULL_STEPS) { rig.scrollBy(-400f / PULL_STEPS) }
        rig.release(-400f, 625f)
        assertEquals(listOf(Haptic.SWIPE_ARMED, Haptic.SWIPE_DISARMED), rig.played)
        assertEquals("a", rig.selected)
    }

    @Test
    fun aRoomPickedFarAwayIsTheVisibleRoomInTheFirstFrame() {
        val rig = rig(listOf("a", "b", "c", "d"))
        rig.swipe.want("c")
        assertEquals("c", rig.swipe.visible)
        assertEquals(0f, rig.swipe.pageOffset("c"))
        rig.show(rig.order, "c")
        rig.frames(1)
        assertEquals("c", rig.swipe.visible)
        assertEquals(0f, rig.swipe.pageOffset("c"))
    }

    @Test
    fun aRoomAddedBeforeTheOthersMidMoveKeepsTheMoveOnItsRooms() {
        val rig = rig()
        rig.swipe.step(1)
        while (rig.swipe.visible != "b") rig.frames(1)
        val before = rig.swipe.progress.value
        val visible = rig.swipe.visible
        rig.show(listOf("new", "a", "b", "c"), rig.selected)
        rig.frames(1)
        assertEquals(visible, rig.swipe.visible)
        assertTrue(abs(rig.swipe.progress.value - before) < 0.2f, "no jump: $before -> ${rig.swipe.progress.value}")
        rig.settle()
        assertEquals(listOf("a", "b"), rig.selections)
        assertEquals(0f, rig.swipe.position.value)
    }

    @Test
    fun leavingMidMoveSelectsTheVisibleRoomPastHalfWay() {
        val rig = rig()
        rig.swipe.step(1)
        while (rig.swipe.visible != "b") rig.frames(1)
        assertTrue(rig.swipe.position.running, "still moving")
        rig.swipe.leaving()
        assertEquals("b", rig.selected)
        assertEquals(listOf("a", "b"), rig.selections)
    }

    @Test
    fun leavingMidMoveBeforeHalfWayKeepsTheRoomItLeft() {
        val rig = rig()
        rig.swipe.step(1)
        rig.frames(2)
        assertEquals("a", rig.swipe.visible)
        rig.swipe.leaving()
        assertEquals("a", rig.selected)
        assertEquals(listOf("a"), rig.selections)
    }

    @Test
    fun aFingerWobblingAroundHalfWayKeepsTheVisibleRoom() {
        val rig = rig()
        rig.swipe.pressed(true)
        val seen = mutableListOf<Key?>()
        for (p in listOf(0.45f, 0.55f, 0.45f, 0.55f, 0.45f)) {
            rig.swipe.position.follow(p)
            rig.frames(1)
            seen += rig.swipe.visible
        }
        assertEquals(List<Key?>(5) { "a" }, seen)
        rig.swipe.position.follow(0.7f)
        rig.frames(1)
        assertEquals("b", rig.swipe.visible, "past the band the next room is visible")
        rig.swipe.position.follow(0.45f)
        rig.frames(1)
        assertEquals("b", rig.swipe.visible, "back inside the band it stays")
    }

    @Test
    fun leavingTheShownRoomMovesToAnotherRoomAtOnce() {
        val rig = rig()
        rig.show(rig.order, "b")
        rig.settle()
        rig.show(listOf("a", "c"), "a")
        rig.frames(2)
        assertEquals("a", rig.selected)
        assertEquals("a", rig.swipe.visible)
    }

    @Test
    fun aRoomThatArrivesLeavesThePageOnScreenInTheFrameItIsAskedFor() {
        val rig = rig(listOf("a"))
        rig.swipe.want("b", listOf("a"))
        rig.swipe.want("b", listOf("a", "b"))
        assertEquals("a", rig.swipe.visible)
        assertEquals(1f, rig.swipe.titleShown("a"))
    }

    @Test
    fun aRoomThatArrivesAndIsShownByItselfDissolvesInPlace() {
        val rig = rig(listOf("a"))
        rig.show(listOf("a", "b"), "b")
        val shifts = mutableListOf<Float>()
        val alphas = mutableListOf<Float>()
        while (!rig.swipe.settled) {
            shifts += listOfNotNull(rig.swipe.pageShift("a"), rig.swipe.pageShift("b"))
            alphas += rig.swipe.pageAlpha("a") + rig.swipe.pageAlpha("b")
            assertEquals(emptyList(), rig.swipe.pillSides, "no pill names the room")
            assertEquals(1f, rig.swipe.fabShown, "the clip button stays")
            rig.frames()
        }
        assertTrue(alphas.size > 5, "the move takes time: ${alphas.size} frames")
        assertTrue(shifts.all { abs(it) == 0f }, "the pages stay in place: $shifts")
        assertTrue(alphas.all { abs(it - 1f) < 0.01f }, "the two pages add up to one: $alphas")
        assertEquals("b", rig.swipe.visible)
        assertEquals(1f, rig.swipe.pageAlpha("b"))
        rig.frames(SETTLE_FRAMES)
        assertEquals(1f, rig.swipe.fabShown)
    }

    @Test
    fun aRoomThatArrivedWhileAnotherWasShownDissolvesWhenItIsFirstShown() {
        val rig = rig(listOf("a"))
        rig.show(listOf("a", "b"), "a")
        rig.settle()
        rig.show(listOf("a", "b"), "b")
        rig.frames(3)
        assertEquals(0f, abs(rig.swipe.pageShift("b")!!))
        rig.settle()

        rig.show(listOf("a", "b"), "a")
        rig.frames(3)
        assertTrue(abs(rig.swipe.pageShift("a")!!) > 0f, "a room seen before travels")
    }

    @Test
    fun aKnownRoomTravels() {
        val rig = rig(listOf("a", "b"))
        rig.show(listOf("a", "b"), "b")
        rig.frames(3)
        assertTrue(abs(rig.swipe.pageShift("b")!!) > 0f)
        assertEquals(1f, rig.swipe.pageAlpha("b"))
    }

    @Test
    fun aPressWhileARoomDissolvesInTurnsItIntoPagingWithoutAJump() {
        for (before in 1..12) {
            val rig = rig(listOf("a"))
            rig.show(listOf("a", "b"), "b")
            rig.frames(before)
            fun drawn() = listOf("a", "b").flatMap { listOf(rig.swipe.pageShift(it) ?: 1f, rig.swipe.pageAlpha(it)) }
            var last = drawn()
            rig.swipe.pressed(true)
            repeat(40) { frame ->
                val now = drawn()
                val jump = last.zip(now).maxOf { (a, b) -> abs(a - b) }
                assertTrue(jump < PAGING_STEP, "frame $frame after a press at $before: $last -> $now")
                last = now
                rig.frames()
            }
            val at = rig.swipe.position.value
            assertEquals(1f, rig.swipe.pageAlpha("a"))
            assertEquals(-at, rig.swipe.pageShift("a")!!, 0.001f, "the page is where paging puts it")
            rig.release(0f, 0f)
            assertEquals(0f, abs(rig.swipe.pageShift(rig.swipe.visible!!)!!))
            assertEquals(1f, rig.swipe.pageAlpha(rig.swipe.visible!!))
        }
    }
}
