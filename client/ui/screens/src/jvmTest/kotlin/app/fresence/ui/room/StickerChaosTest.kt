package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.LocalShakes
import app.fresence.card.tile.Shakes
import app.fresence.card.tile.providesWithMedia
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.ui.model.StickerUi
import app.fresence.ui.room.clip.ink
import app.fresence.ui.room.clip.on
import app.fresence.ui.room.clip.slot
import app.fresence.ui.room.sticker.PileEvent
import app.fresence.ui.room.sticker.PileGrid
import app.fresence.ui.room.sticker.PileState
import app.fresence.ui.room.sticker.StickerViewer
import app.fresence.ui.room.sticker.on
import app.fresence.ui.room.sticker.stickerEdge
import app.fresence.ui.room.sticker.stickerTilt
import app.fresence.ui.room.sticker.turned
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.flow.MutableSharedFlow
import okio.ByteString.Companion.toByteString
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val PILE_SEED = 20261228
private const val PILE_TOUCHES = 200
private const val CANCELLED = "cancelled"
private const val SPREAD = "spread on the desk"
private const val CANCELLED_TAP = "cancelled tap"
private const val CANCEL_SEED = 20261215
private const val CANCEL_TOUCHES = 120
private const val PILE_NOTES = 10
private const val DESK_SEED = 20261227
private const val DESK_TOUCHES = 40
private const val GATHER_ONE_IN = 4
private const val HOLD_FRAMES = 40
private val EMPTY_SPOT = Offset(3f, 3f)
private const val MAX_WAIT_FRAMES = 45
private const val SETTLE_FRAMES = 240
private const val STILL_FRAMES = 8
private const val REST_PX = 1.5f
private const val TAP_REACH_PX = 4f
private const val MISS_MARGIN_PX = 10f
private const val NOTE_ORIGIN_ONE_IN = 4
private const val PILE_MIN_PLAYED = 1
private const val SLOW_TOUCH_FACTOR = 3
private const val CARD_BOTTOM = 400f
private const val HIT_SHARE = 0.8f
private const val SETTLE_ONE_IN = 3
private const val AIM_SHARE = 0.6f
private const val TIP_AIM_DP = 30f
private const val TIP_GRAB_DP = 44f
private const val SHORT_PULL_DP = 210f
private const val FRONT_TILT_SHARE = 0.25f
private const val BAND_SHARE = 0.7f
private val SCRIM_SPOT = Offset(40f, 700f)

@OptIn(ExperimentalTestApi::class)
class StickerChaosTest {
    private class PileRig {
        val shown = mutableStateOf(true)
        val stickers = mutableStateOf(emptyList<StickerUi>())
        var torn = 0
        var closed = 0
        var opened = 1
        val moves = mutableListOf<PileMove>()
        val jerks = MutableSharedFlow<Offset>(extraBufferCapacity = 1)
        val shakes = Shakes(jerks, byTouch = false)
        val scattered get() = shown.value && moves.lastOrNull()?.new?.scattered == true
    }

    private class PileMove(val event: PileEvent, val old: PileState, val new: PileState) {
        override fun toString() = "$event took $old to $new"
    }

    private class Look(val front: Int?, val centres: Map<Int, Offset>) {
        fun sameAs(other: Look) = front == other.front && centres == other.centres
    }

    private fun runPixelless(testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) = runComposeUiTest(testTimeout = testTimeout) { block() }

    private fun note(seed: Int) = StickerUi(
        Sticker(
            id = ByteArray(STICKER_ID_BYTES) { seed.toByte() }.toByteString(),
            made_at = Instant.fromEpochSeconds(1_800_000_000).toWire(),
            paper = Paper.PAPER_YELLOW,
            items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("note $seed", 100, 300, 150, 0))),
        ),
        "Maya",
    )

    @Test
    fun twitchyTouchesLeaveThePileOpenWithSomeFrontOrClosedNeverBetween() {
        val touches = twitchyTouches(PILE_TOUCHES)
        runPixelless(twitchyTimeout(touches * SLOW_TOUCH_FACTOR)) { twitchyPile(touches, PILE_SEED, cancels = false) }
    }

    @Test
    fun twitchyTouchesCancelledByTheSystemLeaveThePileOpenWithSomeFrontAndACancelledTapChangesNothing() {
        val touches = twitchyTouches(CANCEL_TOUCHES)
        runPixelless(twitchyTimeout(touches * SLOW_TOUCH_FACTOR)) { twitchyPile(touches, CANCEL_SEED, cancels = true) }
    }

    private fun ComposeUiTest.look(): Look {
        val nodes = onAllNodes(
            SemanticsMatcher("a pile note") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("pile-") == true },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val centres = mutableMapOf<Int, Offset>()
        var top: Offset? = null
        for (node in nodes) {
            val tag = node.config.getOrNull(SemanticsProperties.TestTag) ?: continue
            val seed = description(node)?.substringAfter("note ")?.substringBefore(",")?.toInt() ?: continue
            centres[seed] = node.boundsInRoot.center
            if (tag == "pile-top") top = node.boundsInRoot.center
        }
        val front = if (top == null) null else centres.entries.first { it.value == top }.key
        return Look(front, centres)
    }

    private fun description(node: SemanticsNode): String? =
        node.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: description(it) }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.grid(): PileGrid {
        val size = onRoot().fetchSemanticsNode().size
        return PileGrid(size.width.toFloat(), size.height.toFloat(), density.density)
    }

    private fun ComposeUiTest.assertGrid(look: Look, what: String) {
        val grid = grid()
        val front = checkNotNull(look.front)
        val off = (look.centres.getValue(front) - grid.frontCentre).getDistance()
        assertTrue(off <= REST_PX * density.density, "$what: the front is not in its slot, at ${look.centres[front]}")
        val listed = look.centres.keys.filter { it != front }.sorted()
        val shifts = listed.mapIndexed { rank, id ->
            val slot = grid.cellCentre(rank)
            val at = look.centres.getValue(id)
            assertTrue(abs(at.x - slot.x) <= REST_PX * density.density, "$what: note $id is off its column, at $at for $slot")
            slot.y - at.y
        }
        if (shifts.isEmpty()) return
        assertTrue(shifts.all { abs(it - shifts.first()) <= REST_PX * density.density }, "$what: the cells are not one grid, shifts $shifts")
        val range = grid.scrollRange(listed.size)
        assertTrue(shifts.first() in range.start - REST_PX..range.endInclusive + REST_PX, "$what: the grid is scrolled to ${shifts.first()}, past its ends")
    }

    private fun ComposeUiTest.pileHost(): PileRig {
        mainClock.autoAdvance = false
        val rig = PileRig()
        val all = (0 until PILE_NOTES).map { note(it + 1) }
        rig.stickers.value = all
        setContent {
            TileTime(Instant.fromEpochSeconds(1_800_000_120), *LocalCardAmbient providesWithMedia CardAmbient(), LocalShakes provides rig.shakes) {
                MaterialTheme(motionScheme = MotionScheme.expressive()) {
                    Box(Modifier.fillMaxSize()) {
                        if (rig.shown.value) {
                            StickerViewer(
                                rig.stickers.value,
                                start = rig.stickers.value.lastIndex,
                                rowBounds = Rect(232f, 364f, 328f, 428f),
                                canTear = { true },
                                onTear = { id ->
                                    rig.stickers.value = rig.stickers.value.filter { it.sticker.id != id.bytes }
                                    rig.torn++
                                    true
                                },
                                onClose = {
                                    rig.closed++
                                    rig.shown.value = false
                                },
                                onMove = { event, old, new -> rig.moves += PileMove(event, old, new) },
                            )
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(2000)
        waitForIdle()
        return rig
    }

    @Test
    fun aSecondFingerTappingTheScrimWhileTheFirstDragsTheFrontLeavesThePileOpen() = runPixelless {
        val rig = pileHost()
        val from = checkNotNull(look().centres[look().front])
        onRoot().performTouchInput {
            down(0, from)
            moveTo(0, from + Offset(0f, 40f), delayMillis = 40L)
            moveTo(0, from + Offset(0f, 80f), delayMillis = 40L)
            down(1, SCRIM_SPOT)
            advanceEventTime(60L)
            up(1)
            moveTo(0, from + Offset(0f, 20f), delayMillis = 40L)
            up(0)
        }
        repeat(SETTLE_FRAMES) { frame() }
        assertEquals(0, rig.closed, "a second finger tapping the scrim during a front drag closed the viewer")
    }

    @Test
    fun aSystemCancelOnTheScrimLeavesThePileOpen() = runPixelless {
        val rig = pileHost()
        onRoot().performTouchInput { down(SCRIM_SPOT) }
        cancelTouch(onRoot())
        repeat(SETTLE_FRAMES) { frame() }
        assertEquals(0, rig.closed, "a cancelled touch on the scrim closed the viewer")
    }

    @Test
    fun aSystemCancelMidDragOfTheFrontReturnsThePileToItsGrid() = runPixelless {
        val rig = pileHost()
        val from = checkNotNull(look().centres[look().front])
        onRoot().performTouchInput {
            down(from)
            moveTo(from + Offset(0f, 60f), delayMillis = 40L)
            moveTo(from + Offset(0f, 90f), delayMillis = 40L)
        }
        repeat(MAX_WAIT_FRAMES) { frame() }
        cancelTouch(onRoot())
        repeat(SETTLE_FRAMES) { frame() }
        assertEquals(0, rig.closed, "a cancelled front drag closed the viewer")
        assertGrid(look(), "after a cancelled front drag")
    }

    @Test
    fun aFastTearFlungBackComesToRestWithTheNextNoteInTheFrontSlot() = runPixelless {
        val rig = pileHost()
        val grid = grid()
        val before = look()
        val front = checkNotNull(before.front)
        val tilt = stickerTilt(before.centres.keys.sorted().indexOf(front)) * FRONT_TILT_SHARE
        var finger = before.centres.getValue(front) + turned(stickerEdge(Paper.PAPER_YELLOW).restTip(grid.frontSide), tilt)
        fun drag(by: Offset, ms: Long, steps: Int = 1) {
            val from = finger
            for (step in 1..steps) {
                finger = from + by * (step.toFloat() / steps)
                val at = mainClock.currentTime
                onRoot().performTouchInput { moveTo(finger, delayMillis = ms / steps) }
                val passed = mainClock.currentTime - at
                if (passed < ms / steps) mainClock.advanceTimeBy(ms / steps - passed)
            }
        }
        onRoot().performTouchInput { down(finger) }
        drag(Offset(-123f, 344f), 5L)
        drag(Offset(-222f, -242f), 33L, steps = 2)
        onRoot().performTouchInput { up() }
        var calm = 0
        var last = look()
        repeat(SETTLE_FRAMES) {
            if (calm >= STILL_FRAMES) return@repeat
            frame()
            val now = look()
            calm = if (now.sameAs(last)) calm + 1 else 0
            last = now
        }
        assertTrue(calm >= STILL_FRAMES, "the pile did not come to rest after the tear")
        assertEquals(1, rig.torn, "the pull did not tear the front")
        assertGrid(last, "a fast tear flung back, at its first rest")
    }

    @Test
    fun anOpenPileListensToTheShakesOfThePhoneAndStopsWhenItCloses() = runPixelless {
        val rig = pileHost()
        assertEquals(1, rig.jerks.subscriptionCount.value, "the open pile does not hear the phone shake")
        runOnIdle { rig.shown.value = false }
        repeat(STILL_FRAMES) { frame() }
        assertEquals(0, rig.jerks.subscriptionCount.value, "the closed pile still holds the shakes")
    }

    @Test
    fun twitchyTouchesAndShakesNeverLoseAStickerOffTheScreenAndATapGathersTheDesk() {
        val touches = twitchyTouches(DESK_TOUCHES)
        runPixelless(twitchyTimeout(touches * SLOW_TOUCH_FACTOR)) { twitchyDesk(touches) }
    }

    private fun ComposeUiTest.twitchyDesk(touches: Int) {
        val rig = pileHost()
        val seed = twitchySeed(DESK_SEED)
        val random = Random(seed)
        val played = mutableMapOf("shaken" to 0, "held" to 0, "twitched" to 0, "gathered" to 0)
        repeat(touches) { touch ->
            if (!rig.shown.value || rig.stickers.value.isEmpty()) {
                repeat(SETTLE_FRAMES) { if (rig.shown.value) frame() }
                runOnIdle {
                    rig.stickers.value = (0 until PILE_NOTES).map { note(it + 1) }
                    rig.shown.value = true
                }
                repeat(SETTLE_FRAMES) { frame() }
            }
            val grid = grid()
            val gathers = rig.scattered && random.nextInt(GATHER_ONE_IN) == 0
            val kind = if (gathers) "gathered" else played.keys.elementAt(random.nextInt(played.size - 1))
            played[kind] = played.getValue(kind) + 1
            val how = when (kind) {
                "shaken" -> turned(Offset(0f, 1f), random.nextFloat() * 360f).also { rig.jerks.tryEmit(it) }.toString()
                "held" -> hold(EMPTY_SPOT, HOLD_FRAMES)
                "gathered" -> hold(EMPTY_SPOT, 2)
                else -> twitch(onRoot(), random, grid.height / 2f, null).text
            }
            val what = "touch $touch of seed $seed, $kind $how"
            repeat(if (gathers) SETTLE_FRAMES else random.nextInt(1, MAX_WAIT_FRAMES)) { frame() }
            if (!rig.shown.value) return@repeat
            val seeds = rig.stickers.value.map { it.sticker.id[0].toInt() }.toSet()
            val look = look()
            assertTrue(look.centres.keys.containsAll(seeds), "$what lost a sticker: ${look.centres.keys} of $seeds")
            look.centres.filterKeys { it in seeds }.forEach { (id, at) ->
                assertTrue(rig.scattered.not() || (at.x in 0f..grid.width && at.y in 0f..grid.height), "$what: note $id is off the screen at $at")
            }
            if (gathers) {
                assertFalse(rig.scattered, "$what left the desk spread")
                assertGrid(look, what)
            }
        }
        assertTrue(touches < DESK_TOUCHES || played.values.all { it >= PILE_MIN_PLAYED }, "not every kind was played: $played")
    }

    private fun ComposeUiTest.hold(at: Offset, frames: Int): String {
        onRoot().performTouchInput { down(at) }
        repeat(frames) { frame() }
        onRoot().performTouchInput { up() }
        return "at $at for $frames frames"
    }

    private fun ComposeUiTest.twitchyPile(touches: Int, fixedSeed: Int, cancels: Boolean) {
        val rig = pileHost()
        val dp = density.density
        val seed = twitchySeed(fixedSeed)
        val random = Random(seed)
        val kinds = listOf("tapped to front", "tapped front", "tapped background", "scrolled or other", "closed", "caught", "second", "torn", SPREAD)
        val played = (if (cancels) kinds + listOf(CANCELLED, CANCELLED_TAP) else kinds).associateWithTo(mutableMapOf()) { 0 }
        fun played(what: String) {
            played[what] = played.getValue(what) + 1
        }

        fun settle(): Boolean {
            var calm = 0
            var last = look()
            repeat(SETTLE_FRAMES) {
                frame()
                val now = look()
                calm = if (now.sameAs(last)) calm + 1 else 0
                last = now
                if (calm >= STILL_FRAMES) return true
            }
            return false
        }

        assertTrue(settle(), "the pile did not come to rest after opening")
        assertGrid(look(), "the open pile")
        var rested = true
        repeat(touches) { touch ->
            if (rig.stickers.value.isEmpty()) {
                repeat(SETTLE_FRAMES) { if (rig.shown.value) frame() }
                assertFalse(rig.shown.value, "touch $touch of seed $seed: the last sticker was torn and the pile stayed open")
            }
            if (!rig.shown.value) {
                frame()
                runOnIdle {
                    rig.stickers.value = (0 until PILE_NOTES).map { note(it + 1) }
                    rig.shown.value = true
                }
                rig.opened++
                assertTrue(settle(), "the pile did not come to rest after reopening")
                rested = true
            }
            val before = look()
            val grid = grid()
            val caught = !rested
            if (caught) played("caught")
            val front = checkNotNull(before.front)
            val aim = before.centres.entries.elementAt(random.nextInt(before.centres.size))
            val reach = (if (aim.key == front) grid.frontSide else grid.cellSide) / 2f * AIM_SHARE
            val tilt = stickerTilt(before.centres.keys.sorted().indexOf(front)) * FRONT_TILT_SHARE
            val tip = before.centres.getValue(front) + turned(stickerEdge(Paper.PAPER_YELLOW).restTip(grid.frontSide), tilt)
            val origin = when (random.nextInt(NOTE_ORIGIN_ONE_IN)) {
                0 -> null
                1 -> Rect(tip, tip).inflate(TIP_AIM_DP * dp)
                else -> Rect(aim.value, aim.value).inflate(reach)
            }
            val tornBefore = rig.torn
            val gesture = twitch(onRoot(), random, grid.height / 2f, origin, cancels = cancels)
            val what = "touch $touch of seed $seed, ${gesture.text}, front $front rested $rested"
            val doubled = "second finger" in gesture.text
            if (gesture.cancelled) played(CANCELLED)
            repeat(random.nextInt(1, MAX_WAIT_FRAMES)) { frame() }
            val settled = random.nextInt(SETTLE_ONE_IN) != 0 && settle()
            if (settled && look().front == null) repeat(SETTLE_FRAMES) { if (rig.shown.value) frame() }
            val shown = rig.shown.value
            val spread = rig.scattered
            if (spread && settled) {
                played(SPREAD)
                hold(EMPTY_SPOT, 2)
                assertTrue(settle(), "$what spread the desk and the pile did not come to rest after a tap gathered it")
                assertFalse(rig.scattered, "$what spread the desk and a tap on its empty place did not gather it")
            }
            if (!shown) {
                played("closed")
                assertEquals(rig.opened, rig.closed, "$what closed ${rig.closed} times for ${rig.opened} opens")
            } else if (settled) {
                assertGrid(look(), what)
            }
            if (settled && !caught && !doubled && (gesture.start - tip).getDistance() <= TIP_AIM_DP * dp) {
                val lifted = gesture.net.getDistance()
                if (gesture.cancelled || lifted <= SHORT_PULL_DP * dp) {
                    assertEquals(tornBefore, rig.torn, "$what let the tip go near its place and the sticker tore")
                } else if (rig.torn > tornBefore) {
                    played("torn")
                    assertEquals(tornBefore + 1, rig.torn, "$what tore more than one sticker")
                }
            }
            if (settled && !spread && !caught && !doubled && gesture.farthest <= TAP_REACH_PX * dp) {
                val radius = { id: Int -> (if (id == front) grid.frontSide else grid.cellSide) / 2f }
                val near = before.centres.minBy { (id, at) -> (at - gesture.start).getDistance() - radius(id) }
                val gap = (near.value - gesture.start).getDistance() - radius(near.key)
                val inView = near.value.y in (grid.viewTop + grid.cellSide * BAND_SHARE)..(grid.viewBottom - grid.cellSide * BAND_SHARE)
                when {
                    gesture.cancelled -> {
                        played(CANCELLED_TAP)
                        assertTrue(shown && look().front == front, "$what was cancelled and the pile changed or closed")
                    }
                    gap > MISS_MARGIN_PX * dp && (gesture.start - tip).getDistance() > TIP_GRAB_DP * dp -> {
                        played("tapped background")
                        assertTrue(!shown, "$what tapped the background and the viewer stayed open")
                    }
                    near.key == front && gap < -radius(front) * (1f - HIT_SHARE) -> {
                        played("tapped front")
                        assertTrue(shown && settled && look().front == front, "$what tapped the front and the pile changed")
                    }
                    near.key != front && inView && gap < -radius(near.key) * (1f - HIT_SHARE) -> {
                        played("tapped to front")
                        assertTrue(shown && settled && look().front == near.key, "$what tapped note ${near.key} and it did not come to the front")
                    }
                    else -> played("scrolled or other")
                }
            }
            if (doubled) played("second")
            rested = settled && shown
        }
        if (rig.shown.value) assertTrue(settle(), "the pile did not come to rest")
        rig.moves.forEach { assertEquals(it.old.on(it.event), it.new, "seed $seed: $it, not what PileState.on gives") }
        val phases = rig.moves.flatMap { listOf(it.old, it.new) }.map { it::class.simpleName }.toSet()
        assertEquals(setOf("Open", "Closing", "Closed"), phases, "seed $seed: the run reaches every phase of the pile")
        if (seed == fixedSeed) {
            val needed = if (cancels) played.filterKeys { it == CANCELLED } else played
            val enough = needed.values.all { it >= PILE_MIN_PLAYED } || touches < (if (cancels) CANCEL_TOUCHES else PILE_TOUCHES)
            assertTrue(enough, "every kind of touch is played: $played")
        }
    }
}
