package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.clip.after
import app.fresence.ui.room.clip.flying
import app.fresence.uikit.BackHandler
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import org.jetbrains.compose.resources.Font
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PAD_SEED = 20261121
private const val PAD_TOUCHES = 150
private const val PAD_CANCEL_SEED = 20261215
private const val PAD_CANCEL_TOUCHES = 100
private const val CANCELLED_TOUCH = "cancelled"
private const val PAD_MAX_WAIT_FRAMES = 45
private const val PAD_SETTLE_FRAMES = 240
private const val PAD_CALM_FRAMES = 4
private const val PAD_REST_PX = 0.5f
private const val PAD_PASS_PX = 1f
private const val PAD_LOG_SIZE = 8
private const val PAD_MIN_PLAYED = 1
private const val PAD_SLOW_FACTOR = 2
private const val BACK_START_ONE_IN = 5
private const val BACK_END_ONE_IN = 6
private const val BACK_COMMIT_ONE_IN = 3
private const val BACK_TOUCH_ONE_IN = 8
private const val BACK_WAIT_ONE_IN = 6
private const val BACK_STEP = 0.35f
private const val RETURN_PER_FRAME = 0.8f
private const val TRAY_ORIGIN_ONE_IN = 2
private const val PAD_GRAB_PX = 6f
private const val SETTLE_ONE_IN = 2

@OptIn(ExperimentalTestApi::class)
class StickerPadChaosTest {
    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private class Rig {
        val input = TestBack()
        val owner = Owner()
        val shown = mutableStateOf(true)
        var draft by mutableStateOf(StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD))
        var closed = 0
        var pageBacks = 0
        val pad: StickerPad? get() = draft.handoff.pad
    }

    private class Look(val shift: Float, val phase: PadPhase, val active: Int, val torn: Boolean, val stage: StickerStage, val screen: List<Offset>) {
        fun sameAs(other: Look) = shift == other.shift && phase == other.phase && active == other.active && torn == other.torn && stage == other.stage &&
            screen.size == other.screen.size && screen.indices.all { screen[it] == other.screen[it] || (screen[it] - other.screen[it]).getDistance() < 0.01f }
    }

    private fun ComposeUiTest.host(): Rig {
        mainClock.autoAdvance = false
        val rig = Rig()
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides rig.owner) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(rig.input)
                    onDispose { dispatcher.removeInput(rig.input) }
                }
                BackHandler { rig.pageBacks++ }
                TileTime(DEMO_START, *LocalCardAmbient providesWithMedia CardAmbient()) {
                    MaterialTheme(motionScheme = MotionScheme.expressive()) {
                        val font = Font(Res.font.material_symbols_rounded)
                        CompositionLocalProvider(LocalSymbolFamily provides remember(font) { FontFamily(font) }) {
                            WithRunner {
                                Box(Modifier.size(STAGE_WIDTH.dp, STAGE_HEIGHT.dp).testTag("stage")) {
                                    if (rig.shown.value) {
                                        StickerDraftLayers(
                                            rig.draft,
                                            onStick = { _, _ -> true },
                                            onClose = {
                                                rig.closed++
                                                rig.shown.value = false
                                            },
                                            warmup = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(1500)
        waitForIdle()
        return rig
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.look(rig: Rig): Look? {
        val pad = rig.pad ?: return null
        val screen = (0..3).map { i ->
            onAllNodesWithTag(padSheetTag(i)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.center ?: Offset.Unspecified
        }
        return Look(pad.trayShift, pad.phase, pad.active, pad.torn, rig.draft.handoff.stage, screen)
    }

    @Test
    fun twitchyTouchesAndBackGesturesLeaveThePadOpenOrClosedNeverBetween() {
        val touches = twitchyTouches(PAD_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches * PAD_SLOW_FACTOR)) { twitchyPad(touches, PAD_SEED, cancels = false) }
    }

    @Test
    fun twitchyTouchesCancelledByTheSystemLeaveThePadOpenOrClosedNeverBetweenAndNeverCloseIt() {
        val touches = twitchyTouches(PAD_CANCEL_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches * PAD_SLOW_FACTOR)) { twitchyPad(touches, PAD_CANCEL_SEED, cancels = true) }
    }

    private fun ComposeUiTest.twitchyPad(touches: Int, fixedSeed: Int, cancels: Boolean) {
        val rig = host()
        val dp = density.density
        val seed = twitchySeed(fixedSeed)
        val random = Random(seed)
        val stage = onNodeWithTag("stage").fetchSemanticsNode().size
        val trayHeight = checkNotNull(rig.pad).trayHeight
        val trayRect = Rect(0f, stage.height - trayHeight, stage.width.toFloat(), stage.height.toFloat())
        val farthest = trayHeight + 24f * dp
        val kinds = listOf("closed by touch", "closed by back", "back cancelled", "back during a touch", "tore", "re-stuck", "caught")
        val played = (if (cancels) kinds + CANCELLED_TOUCH else kinds).associateWith { 0 }.toMutableMap()
        fun played(what: String) {
            played[what] = played.getValue(what) + 1
        }
        val log = ArrayDeque<String>()
        fun note(what: String) {
            log.addLast(what)
            if (log.size > PAD_LOG_SIZE) log.removeFirst()
        }

        var closedAtOpen = 0
        var touchNo = -1
        fun sample() {
            val now = look(rig) ?: return
            if (!rig.shown.value) return
            assertTrue(now.shift >= -PAD_PASS_PX * dp, "seed $seed touch $touchNo: the tray is ${now.shift} px, above its place, after $log")
            assertTrue(now.shift <= farthest + PAD_PASS_PX * dp, "seed $seed: the tray is ${now.shift} px, past its end $farthest, after $log")
        }

        fun settle(): Boolean {
            var calm = 0
            var last = look(rig)
            repeat(PAD_SETTLE_FRAMES) {
                frame()
                sample()
                val now = look(rig)
                val same = if (now == null || last == null) now == last else now.sameAs(last)
                val editorGone = rig.draft.handoff.stage != StickerStage.PAD || !rig.draft.handoff.editorClosing && rig.draft.handoff.padReveal == null
                val idle = editorGone && rig.pad?.let { !it.moving && !it.kick.isRunning && !it.tilt.isRunning } != false
                calm = if (same && idle) calm + 1 else 0
                last = now
                if (calm >= PAD_CALM_FRAMES) return true
            }
            return false
        }

        fun reopen() {
            runOnIdle { rig.shown.value = false }
            frame()
            rig.draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD)
            runOnIdle { rig.shown.value = true }
            closedAtOpen = rig.closed
            repeat(PAD_CALM_FRAMES) { frame() }
            assertTrue(settle(), "the pad did not come to rest after opening")
        }

        var backEvents = 0
        var committedOnPads = 0
        var startedOn: PadPhase? = null
        fun event(phase: BackFixture.Phase, progress: Float) {
            backEvents++
            val pad = rig.pad
            val pageBacks = rig.pageBacks
            val phaseBefore = pad?.phase
            rig.input.dispatch(BackFixture.Event(phase, progress, NavigationEvent.EDGE_LEFT, 0f, mainClock.currentTime))
            if (phase == BackFixture.Phase.STARTED) startedOn = phaseBefore
            val owned = phase == BackFixture.Phase.COMPLETED && startedOn == PadPhase.PADS && phaseBefore == PadPhase.PADS && rig.shown.value
            if (owned) committedOnPads++
            if (owned) {
                assertEquals(pageBacks, rig.pageBacks, "seed $seed: a back committed on the open pad went to the page under it after $log")
            }
            note("back $phase $progress at ${mainClock.currentTime} ms while ${pad?.phase}, page backs $pageBacks to ${rig.pageBacks}")
        }
        var progress: Float? = null
        fun backStep() {
            val now = progress
            if (!rig.shown.value) {
                if (now != null) event(BackFixture.Phase.CANCELLED, 0f)
                progress = null
                return
            }
            if (now == null) {
                if (random.nextInt(BACK_START_ONE_IN) != 0) return
                event(BackFixture.Phase.STARTED, 0f)
                progress = 0f
                return
            }
            when (random.nextInt(BACK_END_ONE_IN)) {
                0 -> {
                    event(BackFixture.Phase.CANCELLED, 0f)
                    progress = null
                    played("back cancelled")
                }
                1 -> if (random.nextInt(BACK_COMMIT_ONE_IN) == 0) {
                    event(BackFixture.Phase.COMPLETED, now)
                    progress = null
                }
                else -> {
                    val next = (now + (random.nextFloat() * 2f - 0.8f) * BACK_STEP).coerceIn(0f, 1f)
                    progress = next
                    event(BackFixture.Phase.PROGRESSED, next)
                }
            }
        }
        fun finishBack() {
            var now = progress ?: return
            if (!rig.shown.value) {
                event(BackFixture.Phase.CANCELLED, 0f)
                progress = null
                return
            }
            if (random.nextInt(BACK_COMMIT_ONE_IN) == 0) {
                event(BackFixture.Phase.COMPLETED, now)
            } else {
                while (now > 0f && rig.shown.value) {
                    now = if (now < 0.005f) 0f else now * RETURN_PER_FRAME
                    event(BackFixture.Phase.PROGRESSED, now)
                    frame()
                    sample()
                }
                if (rig.shown.value) event(BackFixture.Phase.CANCELLED, 0f)
                played("back cancelled")
            }
            progress = null
        }

        assertTrue(settle(), "the pad did not come to rest")
        var rested = true
        repeat(touches) { touch ->
            touchNo = touch
            if (!rig.shown.value || rig.draft.handoff.stage != StickerStage.PAD) {
                reopen()
                rested = true
            }
            val pad = checkNotNull(rig.pad)
            if (!rested) played("caught")
            val closedBefore = rig.closed
            val eventsBefore = backEvents
            val committedBefore = committedOnPads
            val padRects = (0..3).map { pad.pad(it).inflate(PAD_GRAB_PX * dp) }
            val origin = if (random.nextInt(TRAY_ORIGIN_ONE_IN) == 0) null else trayRect
            val gesture = twitch(onNodeWithTag("stage"), random, stage.height.toFloat(), origin, cancels = cancels) {
                if (progress != null || random.nextInt(BACK_TOUCH_ONE_IN) == 0) backStep()
                sample()
            }
            val backTouched = progress != null || backEvents != eventsBefore
            if (backTouched) played("back during a touch")
            fun what() = "touch $touch of seed $seed, ${gesture.text}, rested $rested, after $log"
            repeat(random.nextInt(1, PAD_MAX_WAIT_FRAMES)) {
                frame()
                sample()
                if (random.nextInt(BACK_WAIT_ONE_IN) == 0) backStep()
            }
            finishBack()
            val settled = random.nextInt(SETTLE_ONE_IN) == 0 && settle()
            val shown = rig.shown.value
            val after = look(rig)
            val onPad = padRects.any { it.contains(gesture.start) }
            if (rig.draft.handoff.stage == StickerStage.EDITOR) {
                played("tore")
                assertTrue(onPad || !rested, "${what()} tore a pad although no finger went down on one")
                rested = false
                return@repeat
            }
            if (gesture.cancelled) played(CANCELLED_TOUCH)
            if (!shown) {
                if (gesture.cancelled && rested && backEvents == eventsBefore) assertTrue(false, "${what()} closed the pad on a touch the system cancelled")
                if (rig.closed - closedBefore == 0) {
                    assertTrue(false, "${what()} hid the pad without a close")
                }
                assertEquals(closedAtOpen + 1, rig.closed, "${what()} closed the pad ${rig.closed - closedAtOpen} times")
                played(if (backEvents != eventsBefore) "closed by back" else "closed by touch")
                rested = false
                return@repeat
            }
            assertEquals(closedAtOpen, rig.closed, "${what()} closed an open pad")
            if (settled && after != null) {
                val tail = "tray ${after.shift}, phase ${after.phase}, active ${after.active}, torn ${after.torn}, covered ${rig.draft.handoff.covered}," +
                    "flying ${pad.flying}, draft torn ${rig.draft.handoff.torn}, revealing ${rig.draft.handoff.padReveal != null}, editor closing ${rig.draft.handoff.editorClosing}"
                assertTrue(abs(after.shift) <= PAD_REST_PX * dp, "${what()} rests between open and closed: $tail")
                assertEquals(PadPhase.PADS, after.phase, "${what()} rests in ${after.phase}: $tail")
                assertEquals(-1, after.active, "${what()} rests with a pad lifted: $tail")
                assertTrue(!after.torn, "${what()} rests torn: $tail")
                (0..3).forEach { i ->
                    val drawn = after.screen[i]
                    val model = pad.pad(i).center
                    val placed = drawn != Offset.Unspecified && (drawn - model).getDistance() <= dp
                    assertTrue(placed, "${what()} draws pad $i at $drawn, the model says $model: $tail")
                }
                if (committedOnPads != committedBefore) assertTrue(false, "${what()} committed a back on the pads and the pad stayed open")
                if (onPad) played("re-stuck")
            }
            rested = settled
        }
        if (rig.shown.value && rig.draft.handoff.stage == StickerStage.PAD) assertTrue(settle(), "the pad did not come to rest")
        if (seed == fixedSeed) {
            val needed = if (cancels) played.filterKeys { it == CANCELLED_TOUCH } else played
            assertTrue(needed.values.all { it >= PAD_MIN_PLAYED }, "every kind of touch is played: $played")
        }
    }

    private companion object {
        const val STAGE_WIDTH = 360
        const val STAGE_HEIGHT = 760
    }
}
