package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.toWire
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.model.StickerUi
import app.fresence.ui.room.clip.ink
import app.fresence.ui.room.label
import app.fresence.uikit.BackHandler
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString.Companion.toByteString
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class StickerViewerBackTest {
    private fun runBare(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

    private class Rig {
        val input = TestBack()
        val shown = mutableStateOf(true)
        var closed = 0
        var pageBacks = 0
        var pilfered = false
        var restWidth = 0f
    }

    private fun note(seed: Int, text: String) = StickerUi(
        Sticker(
            id = ByteArray(STICKER_ID_BYTES) { seed.toByte() }.toByteString(),
            made_at = Instant.fromEpochSeconds(1_800_000_000).toWire(),
            paper = Paper.PAPER_YELLOW,
            items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 300, 150, 0))),
        ),
        "Maya",
    )

    private fun ComposeUiTest.host(opening: Boolean = false): Rig {
        mainClock.autoAdvance = false
        val rig = Rig()
        val stickers = listOf(note(1, "first"), note(2, "top"))
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(rig.input)
                onDispose { dispatcher.removeInput(rig.input) }
            }
            BackHandler { rig.pageBacks++ }
            TileTime(Instant.fromEpochSeconds(1_800_000_120), *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme(motionScheme = MotionScheme.expressive()) {
                    Box(
                        Modifier.fillMaxSize().pointerInput(rig) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (rig.pilfered && !it.pressed) it.consume() }
                                }
                            }
                        },
                    ) {
                        if (rig.shown.value) {
                            StickerViewer(
                                stickers,
                                start = stickers.lastIndex,
                                rowBounds = Rect(232f, SLOT_Y, 328f, 428f),
                                canTear = { true },
                                onTear = { true },
                                onClose = {
                                    rig.closed++
                                    rig.shown.value = false
                                },
                            )
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(1500)
        waitForIdle()
        rig.restWidth = topWidth()
        if (opening) {
            runOnIdle { rig.shown.value = false }
            frame()
            runOnIdle { rig.shown.value = true }
            repeat(4) { frame() }
        }
        return rig
    }

    private fun ComposeUiTest.topWidth() = onNodeWithTag("pile-top").fetchSemanticsNode().size.width.toFloat()

    private fun ComposeUiTest.pose(rig: Rig): Float? {
        if (onAllNodesWithTag("pile-top").fetchSemanticsNodes().isEmpty()) return null
        val inRow = with(density) { NoteSize.toPx() }
        return (topWidth() - inRow) / (rig.restWidth - inRow)
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.play(rig: Rig, phone: String, kind: String, skipStart: Boolean = false, afterCommit: () -> Unit = {}): List<Float> {
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        BackFixture.load("$phone/handler-$kind").events.drop(if (skipStart) 1 else 0).forEach { event ->
            val group = groups.lastOrNull()
            if (group != null && event.atMillis - group.first().atMillis < 8) group += event else groups += mutableListOf(event)
        }
        val frames = mutableListOf<Float>()
        fun sample() {
            frame()
            pose(rig)?.let { frames += it }
        }
        groups.forEachIndexed { at, group ->
            group.forEach { rig.input.dispatch(it) }
            sample()
            if (group.any { it.phase == BackFixture.Phase.COMPLETED }) afterCommit()
            val next = groups.getOrNull(at + 1)
            if (next != null) repeat(((next.first().atMillis - group.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) { sample() }
        }
        repeat(60) { sample() }
        return frames
    }

    private fun assertContinuous(frames: List<Float>, label: String) {
        val steps = frames.zipWithNext { a, b -> abs(b - a) }
        steps.forEachIndexed { at, step ->
            val neighbours = max(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
            assertTrue(step <= MAX_STEP || step <= 2f * neighbours, "$label jumps at $at: $frames")
        }
        assertTrue(frames.max() < 1f + OVERSHOOT, "$label overshot the pile: $frames")
        assertTrue(frames.min() > -OVERSHOOT, "$label overshot the row: $frames")
    }

    @Test
    fun commitClosesFromTheDrawnPoseIntoTheRowOnce() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling", "button")) {
                runBare {
                    val rig = host()
                    val frames = play(rig, phone, kind)
                    assertContinuous(frames, "$phone/$kind")
                    assertTrue(frames.min() < 0.05f, "$phone/$kind did not reach the row: $frames")
                    val release = frames.indexOfFirst { it < 1f - BACK_REACH - OVERSHOOT }
                    if (release >
                        0
                    ) {
                        assertTrue(frames.drop(release).zipWithNext().all { (a, b) -> b <= a + 0.002f }, "$phone/$kind reversed after commit: $frames")
                    }
                    assertEquals(1, rig.closed, "$phone/$kind")
                    assertEquals(0, rig.pageBacks, "$phone/$kind")
                }
            }
        }
    }

    @Test
    fun aSwipeScrubsOnlyThePartialReachOfTheClose() {
        for (phone in PHONES) {
            runBare {
                val rig = host()
                val events = BackFixture.load("$phone/handler-commit").events.filter { it.phase != BackFixture.Phase.COMPLETED }
                events.forEach {
                    rig.input.dispatch(it)
                    frame()
                }
                repeat(30) { frame() }
                val held = checkNotNull(pose(rig))
                assertEquals(1f - BACK_REACH * events.last().progress, held, 0.02f, "$phone held pose")
                assertEquals(0, rig.closed)
            }
        }
    }

    @Test
    fun cancelsReturnThePileToRestAndKeepItOpen() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                runBare {
                    val rig = host()
                    val frames = play(rig, phone, kind)
                    assertTrue(frames.min() < 0.9f, "$phone/$kind did not preview: $frames")
                    assertContinuous(frames, "$phone/$kind")
                    assertEquals(1f, frames.last(), 0.01f)
                    assertEquals(0, rig.closed)
                    assertEquals(0, rig.pageBacks)
                    rig.input.back()
                    repeat(90) { frame() }
                    assertEquals(1, rig.closed, "$phone/$kind no longer closes on back")
                }
            }
        }
    }

    @Test
    fun aSwipeDuringTheOpenTakesTheDrawnPoseWithNoStaleFrame() {
        for (phone in PHONES) {
            runBare {
                val rig = host(opening = true)
                frame()
                val before = checkNotNull(pose(rig))
                assertTrue(before in 0.05f..0.95f, "$phone is not opening: $before")
                val start = BackFixture.load("$phone/handler-cancel-late").events.first()
                rig.input.dispatch(start)
                val taken = (1..3).map {
                    frame()
                    checkNotNull(pose(rig))
                }
                val path = listOf(before) + taken
                assertTrue(path.zipWithNext().all { (a, b) -> b - a > 0f && b - a < TAKE_STEP }, "$phone stale or jumped at take: $path")
                val frames = path + play(rig, phone, "cancel-late", skipStart = true)
                assertContinuous(frames, "$phone opening")
                assertEquals(1f, frames.last(), 0.01f)
                assertEquals(0, rig.closed)
                assertEquals(0, rig.pageBacks)
            }
        }
    }

    @Test
    fun aSecondBackDuringTheCloseLandsOnWhatIsUnder() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "button")) {
                runBare {
                    val rig = host()
                    var poseAtSecond = 0f
                    val frames = play(rig, phone, kind) {
                        poseAtSecond = checkNotNull(pose(rig))
                        rig.input.back()
                    }
                    assertEquals(1, rig.pageBacks, "$phone/$kind")
                    assertEquals(1, rig.closed, "$phone/$kind")
                    assertTrue(frames.min() < 0.05f, "$phone/$kind")
                    assertTrue(poseAtSecond > 0.05f, "$phone/$kind")
                }
            }
        }
    }

    @Test
    fun aTouchTheSystemTakesForBackNeitherClosesNorCyclesThePile() {
        for (onNote in listOf(false, true)) {
            runBare {
                val rig = host()
                val at = if (onNote) onNodeWithTag("pile-top").fetchSemanticsNode().boundsInRoot.center else Offset(8f, 60f)
                rig.pilfered = true
                onRoot().performTouchInput {
                    down(at)
                    repeat(10) {
                        moveBy(Offset(0f, 30f))
                        mainClock.advanceTimeBy(16)
                    }
                    up()
                }
                rig.pilfered = false
                repeat(90) { frame() }
                assertEquals(0, rig.closed, "onNote=$onNote")
                assertEquals(1f, checkNotNull(pose(rig)), 0.01f)
            }
        }
    }

    @Test
    fun aBackSwipeTheSystemCancelsOnTheEmptyBackgroundKeepsThePileOpen() {
        for (moved in listOf(0f, 3f)) {
            runBare {
                val rig = host()
                onRoot().performTouchInput {
                    down(Offset(3f, 60f))
                    if (moved > 0f) {
                        moveBy(Offset(moved, 0f))
                        mainClock.advanceTimeBy(16)
                    }
                }
                cancelTouch(onRoot())
                repeat(90) { frame() }
                assertEquals(0, rig.closed, "moved=$moved")
                assertEquals(1f, checkNotNull(pose(rig)), 0.01f, "moved=$moved")
                onRoot().performTouchInput {
                    down(Offset(8f, 60f))
                    up()
                }
                repeat(90) { frame() }
                assertEquals(1, rig.closed, "a plain tap on the background still closes")
            }
        }
    }

    @Test
    fun aCancelledBackSwipeLeavesTheStickerPileOpen() {
        for (onNote in listOf(false, true)) {
            for (moved in listOf(0f, 3f)) {
                runBare {
                    val rig = host()
                    val at = if (onNote) onNodeWithTag("pile-top").fetchSemanticsNode().boundsInRoot.center else Offset(3f, 60f)
                    rig.pilfered = true
                    onRoot().performTouchInput {
                        down(at)
                        if (moved > 0f) {
                            moveBy(Offset(moved, 0f))
                            mainClock.advanceTimeBy(16)
                        }
                        up()
                    }
                    rig.pilfered = false
                    repeat(90) { frame() }
                    assertEquals(0, rig.closed, "onNote=$onNote moved=$moved")
                    assertEquals(1f, checkNotNull(pose(rig)), 0.01f, "onNote=$onNote moved=$moved")
                }
            }
        }
    }

    @Test
    fun twitchyCancelledTouchesAnywhereLeaveThePileOpenAndUnshuffled() = runBare {
        val rig = host()
        val random = Random(CANCEL_SEED)
        val size = onRoot().fetchSemanticsNode().size
        fun frontCentre() = onNodeWithTag("pile-top").fetchSemanticsNode().boundsInRoot.center
        val front = frontCentre()
        repeat(CANCEL_TOUCHES) { touch ->
            val at = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
            val pulled = Offset(random.nextFloat() * CANCEL_PULL_PX, random.nextFloat() * CANCEL_PULL_PX)
            rig.pilfered = true
            onRoot().performTouchInput {
                down(at)
                if (random.nextBoolean()) {
                    moveBy(pulled)
                    mainClock.advanceTimeBy(random.nextLong(1, 40))
                }
                up()
            }
            rig.pilfered = false
            repeat(random.nextInt(1, CANCEL_WAIT_FRAMES)) { frame() }
            assertEquals(0, rig.closed, "touch $touch at $at closed the pile")
        }
        repeat(90) { frame() }
        assertTrue((frontCentre() - front).getDistance() <= 0.5f, "the front rests at ${frontCentre()}, not $front")
    }

    private companion object {
        const val CANCEL_SEED = 20261121
        const val CANCEL_TOUCHES = 120
        const val CANCEL_PULL_PX = 3f
        const val CANCEL_WAIT_FRAMES = 20
        const val SLOT_Y = 364f
        const val MAX_STEP = 0.03f
        const val TAKE_STEP = 0.2f
        const val OVERSHOOT = 0.01f
        val PHONES = listOf("23021RAAEG", "PJZ110")
    }
}
