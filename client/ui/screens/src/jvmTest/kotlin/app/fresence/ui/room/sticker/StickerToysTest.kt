package app.fresence.ui.room.sticker

import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Paper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val FRAME_MS = 16
private const val HOLD_MS = 700
private const val REST_MS = 2500
private const val REST_PX = 1.5f
private const val STICKERS = 5
private const val MAX_FRAME_JUMP = 90f
private val BACKGROUND = Offset(8f, 700f)
private val CORNER = Offset(2f, 2f)
private val DOWN = Offset(0f, 1f)

@OptIn(ExperimentalTestApi::class)
class StickerToysTest {
    private class Rig(val pile: StickerPile, val notes: List<PileNote>, val scope: CoroutineScope, val torn: List<ByteString>) {
        val front get() = notes.last()
        val scattered get() = pile.state.scattered

        fun centres() = notes.map { pile.pose(it).centre }
    }

    private fun ComposeUiTest.rig(): Rig {
        mainClock.autoAdvance = false
        val ids = (1..STICKERS).map { "s$it".encodeUtf8() }
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        val torn = mutableListOf<ByteString>()
        setContent {
            scope = rememberCoroutineScope()
            pile =
                remember { StickerPile(scope, MotionScheme.expressive(), 1f, ids = { ids }, canTear = { true }, onTear = { torn.add(it) }, initialOrder = ids) }
        }
        pile.grid = PileGrid(390f, 844f, 1f)
        val notes = ids.map { pile.note(it, 0f, Paper.PAPER_YELLOW) }
        notes.forEach { it.row = Pose(Offset(300f, 390f), 44f, 0f) }
        scope.launch {
            pile.open()
            pile.regroup()
        }
        frames(REST_MS)
        return Rig(pile, notes, scope, torn)
    }

    private fun ComposeUiTest.frames(ms: Int, each: () -> Unit = {}) = repeat(ms / FRAME_MS) {
        mainClock.advanceTimeByFrame()
        waitForIdle()
        each()
    }

    private fun ComposeUiTest.press(rig: Rig, at: Offset, ms: Int) {
        val touch = rig.pile.touch(at)
        frames(ms)
        rig.pile.release(touch, Offset.Zero)
    }

    private fun ComposeUiTest.scattered(): Rig = rig().also {
        press(it, BACKGROUND, HOLD_MS)
        frames(REST_MS)
        assertTrue(it.scattered, "a hold on the background did not scatter the pile")
    }

    private fun assertInSlots(rig: Rig, what: String) = rig.notes.forEach { note ->
        val slot = rig.pile.target(note.id).first
        val pose = rig.pile.pose(note)
        assertTrue((pose.centre - slot.centre).getDistance() <= REST_PX, "$what: a sticker is at ${pose.centre}, its slot at ${slot.centre}")
        assertTrue(abs(pose.size - slot.size) <= REST_PX, "$what: a sticker is ${pose.size} wide, its slot ${slot.size}")
    }

    private fun assertOnScreen(rig: Rig, what: String) = rig.centres().forEach {
        assertTrue(it.x in 0f..rig.pile.grid.width && it.y in 0f..rig.pile.grid.height, "$what: a sticker is off the screen at $it")
    }

    @Test
    fun aTapOnTheFrontWobblesItAndLeavesThePileAsItWas() = runComposeUiTest {
        val rig = rig()
        val order = rig.pile.order
        press(rig, rig.pile.pose(rig.front).centre, FRAME_MS * 3)
        var peak = 0f
        frames(REST_MS) { peak = maxOf(peak, abs(rig.front.squash.value)) }
        assertTrue(peak in 0.02f..0.14f, "the wobble peaked at $peak")
        assertEquals(0f, rig.front.squash.value)
        assertEquals(1f, rig.front.squeeze.value)
        assertEquals(order, rig.pile.order)
        assertTrue(rig.pile.state.interactive)
    }

    @Test
    fun aHoldOnTheFrontKeepsItSqueezedUntilTheFingerLifts() = runComposeUiTest {
        val rig = rig()
        val touch = rig.pile.touch(rig.pile.pose(rig.front).centre)
        frames(HOLD_MS)
        assertEquals(SQUEEZE, rig.front.squeeze.value, 0.005f)
        rig.pile.release(touch, Offset.Zero)
        frames(REST_MS)
        assertEquals(1f, rig.front.squeeze.value)
        assertFalse(rig.scattered)
    }

    @Test
    fun aHoldOnTheBackgroundScattersAndATapOnTheEmptyDeskGathersEveryStickerIntoItsSlot() = runComposeUiTest {
        val rig = scattered()
        assertOnScreen(rig, "after the scatter")
        press(rig, CORNER, FRAME_MS * 3)
        frames(REST_MS)
        assertFalse(rig.scattered)
        assertTrue(rig.pile.state.interactive, "the tap that gathers the desk closed the pile")
        assertInSlots(rig, "after the gather")
    }

    @Test
    fun aShortTouchOnTheBackgroundStillClosesThePile() = runComposeUiTest {
        val rig = rig()
        press(rig, BACKGROUND, FRAME_MS * 4)
        assertFalse(rig.pile.state.interactive)
        frames(HOLD_MS)
        assertFalse(rig.scattered)
    }

    @Test
    fun shakingThePhoneScattersThePileAndShakingAgainThrowsTheStickersAbout() = runComposeUiTest {
        val rig = rig()
        rig.pile.shake(DOWN)
        assertTrue(rig.scattered)
        frames(REST_MS)
        val spread = rig.centres()
        rig.pile.shake(DOWN)
        frames(REST_MS)
        val moved = rig.centres().zip(spread) { now, was -> (now - was).getDistance() }
        assertTrue(moved.any { it > 20f }, "the second shake moved nothing: $moved")
        assertOnScreen(rig, "after the second shake")
    }

    @Test
    fun aShakeWhileTheFrontIsBeingPeeledNeverTearsIt() = runComposeUiTest {
        val rig = rig()
        val touch = rig.pile.touch(rig.pile.tipStage(rig.front))
        rig.pile.drag(touch, Offset(-300f, 0f))
        rig.pile.shake(DOWN)
        frames(HOLD_MS)
        rig.pile.release(touch, Offset.Zero)
        frames(REST_MS)
        assertEquals(emptyList(), rig.torn, "the shaken sticker was torn when the finger lifted")
        assertFalse(rig.front.free)
        press(rig, CORNER, FRAME_MS * 3)
        frames(REST_MS)
        assertInSlots(rig, "after a shaken peel")
    }

    @Test
    fun aStickerDraggedOnTheDeskFollowsTheFingerAndRisesOverTheOthers() = runComposeUiTest {
        val rig = scattered()
        val note = rig.notes.first()
        val from = rig.pile.pose(note).centre
        val touch = rig.pile.touch(from)
        val to = Offset(195f, 420f) - from
        repeat(20) {
            rig.pile.drag(touch, to * ((it + 1) / 20f))
            frames(FRAME_MS)
        }
        frames(HOLD_MS)
        assertTrue((rig.pile.pose(note).centre - from - to).getDistance() < 12f, "the sticker lags the finger: ${rig.pile.pose(note).centre}")
        assertEquals(note, rig.notes.maxBy { rig.pile.layer(it, 0, false) })
        rig.pile.release(touch, Offset.Zero)
        frames(REST_MS)
        assertTrue(rig.scattered)
        assertEquals(rig.front.id, rig.pile.front())
    }

    @Test
    fun leavingFromTheDeskFliesEveryStickerIntoTheRowWithoutAJump() = runComposeUiTest {
        val rig = scattered()
        var last = rig.centres()
        var jump = 0f
        rig.pile.leaveDesk()
        rig.scope.launch { rig.pile.close() }
        frames(REST_MS) {
            val now = rig.centres()
            jump = maxOf(jump, now.zip(last) { a, b -> (a - b).getDistance() }.max())
            last = now
        }
        assertTrue(jump < MAX_FRAME_JUMP, "a sticker jumped $jump px in one frame")
        rig.notes.forEach { assertTrue((rig.pile.pose(it).centre - it.row.centre).getDistance() <= REST_PX, "missed the row: ${rig.pile.pose(it).centre}") }
    }

    @Test
    fun aStickerThatArrivesWhileTheDeskIsSpreadLandsOnIt() = runComposeUiTest {
        mainClock.autoAdvance = false
        val first = listOf("s1".encodeUtf8(), "s2".encodeUtf8())
        val late = "s3".encodeUtf8()
        var listed by mutableStateOf(first)
        lateinit var pile: StickerPile
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            pile = remember { StickerPile(scope, MotionScheme.expressive(), 1f, ids = { listed }, initialOrder = first) }
        }
        pile.grid = PileGrid(390f, 844f, 1f)
        first.forEach { pile.note(it, 0f, Paper.PAPER_YELLOW) }
        scope.launch { pile.open() }
        frames(REST_MS)
        pile.shake(DOWN)
        frames(REST_MS)
        listed = first + late
        pile.order = listOf(late) + first
        val note = pile.note(late, 0f, Paper.PAPER_YELLOW)
        scope.launch { pile.regroup() }
        frames(REST_MS)
        assertTrue(note.body.on, "the new sticker stayed in a grid slot over the desk")
    }
}
