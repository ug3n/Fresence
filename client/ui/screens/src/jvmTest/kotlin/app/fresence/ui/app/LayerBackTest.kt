package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.NavigationEventState
import androidx.navigationevent.compose.rememberNavigationEventState
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LayerBack
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.SettleValue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LayerBackTest {
    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private class Rig {
        val input = TestBack()
        val owner = Owner()
        val open = mutableStateOf(true)
        lateinit var back: LayerBack
        lateinit var settle: SettleValue
        var drawn = 0f
        var takes = 0
        var tookRunningOpen = false
        var commits = 0
        var cancels = 0
        var refusals = 0
        var closes = 0
        var pageBacks = 0
        var handoff = 0f
        var handoffSpeed = 0f
    }

    private fun ComposeUiTest.host(scrub: Boolean = false, canClose: Boolean = true, initiallyClosing: Boolean = false): Rig {
        val rig = Rig()
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides rig.owner) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(rig.input)
                    onDispose { dispatcher.removeInput(rig.input) }
                }
                BackHandler { rig.pageBacks++ }
                val scope = rememberCoroutineScope()
                rig.settle = remember { Settle(0f, scope, Motion.page(0.0005f)) }
                rig.back = remember {
                    if (scrub) {
                        LayerBack.scrub(
                            value = { rig.settle.value },
                            velocity = { rig.settle.velocity },
                            take = {
                                if (rig.takes++ == 0) rig.tookRunningOpen = rig.settle.running
                                rig.settle.stop()
                            },
                            pose = { 1f - 0.35f * it },
                        )
                    } else {
                        LayerBack().apply { if (initiallyClosing) close(TRAVEL) }
                    }
                }
                fun handoff(value: Float, speed: Float, target: Float) {
                    rig.handoff = value
                    rig.handoffSpeed = speed
                    if (scrub) {
                        assertFalse(rig.settle.running, "handoff must happen while the layer's Settle is at rest")
                        rig.settle.follow(value)
                        assertEquals(value, rig.settle.value, "handoff left a stale value")
                        rig.settle.settle(target, speed)
                    }
                }
                LayerBackHandler(
                    rig.back,
                    open = rig.open.value,
                    travel = { TRAVEL },
                    action = FrameAction.SHEET,
                    canClose = { canClose },
                    onCommit = { value, speed ->
                        rig.commits++
                        handoff(value, speed, 0f)
                    },
                    onCancel = { value, speed ->
                        rig.cancels++
                        handoff(value, speed, 1f)
                    },
                    onRefuse = { rig.refusals++ },
                    closed = { rig.closes++ },
                )
                if (scrub) LaunchedEffect(Unit) { rig.settle.settle(1f) }
                Box(Modifier.size(300.dp).drawBehind { rig.drawn = if (scrub && !rig.back.active) rig.settle.value else rig.back.value })
            }
        }
        repeat(3) { frame() }
        return rig
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.play(rig: Rig, fixture: BackFixture, each: (Float, Int) -> Unit = { _, _ -> }): List<Float> {
        val frames = mutableListOf<Float>()
        var progress = 0f
        var gesture = 0
        fun sample() {
            frame()
            frames += rig.drawn
            each(progress, gesture)
        }
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        for (event in fixture.events) {
            val previous = groups.lastOrNull()
            if (previous != null && event.atMillis - previous.first().atMillis < 8) previous += event else groups += mutableListOf(event)
        }
        groups.forEachIndexed { at, events ->
            events.forEach {
                if (it.phase == BackFixture.Phase.STARTED) gesture++
                if (it.phase == BackFixture.Phase.STARTED || it.phase == BackFixture.Phase.PROGRESSED) progress = it.progress
                rig.input.dispatch(it)
            }
            sample()
            val next = groups.getOrNull(at + 1)
            if (next != null) repeat(((next.first().atMillis - events.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) { sample() }
        }
        repeat(45) { sample() }
        return frames
    }

    private fun assertContinuous(frames: List<Float>, label: String) {
        val steps = frames.zipWithNext { a, b -> abs(b - a) }
        steps.forEachIndexed { at, step ->
            val neighbours = max(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
            assertTrue(step <= TRAVEL * 0.03f || step <= 2f * neighbours, "$label jumps at $at: $frames")
        }
        assertTrue(frames.min() > -1f, "$label overshot rest")
        assertTrue(frames.max() < TRAVEL + 1f, "$label overshot the exit")
    }

    @Test
    fun carryOffCommitsAndClosesOnceFromTheDrawnPose() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling", "right-edge", "button")) {
                runComposeUiTest {
                    val rig = host()
                    val frames = play(rig, BackFixture.load("$phone/handler-$kind"))
                    assertContinuous(frames, "$phone/$kind")
                    assertEquals(TRAVEL, rig.drawn)
                    assertEquals(1, rig.commits)
                    assertEquals(1, rig.closes)
                    assertEquals(0, rig.cancels)
                    assertEquals(0, rig.pageBacks)
                    repeat(10) { frame() }
                    assertEquals(1, rig.closes)
                }
            }
        }
    }

    @Test
    fun carryOffReturnsFromCancelsIncludingFiveStartsDuringTheReturn() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                runComposeUiTest {
                    val rig = host()
                    val frames = play(rig, BackFixture.load("$phone/handler-$kind"))
                    assertTrue(frames.max() > 5f)
                    assertContinuous(frames, "$phone/$kind")
                    assertEquals(0f, rig.drawn)
                    assertEquals(if (kind == "cancel-5") 5 else 1, rig.cancels)
                    assertEquals(0, rig.commits)
                    assertEquals(0, rig.closes)
                    assertEquals(0, rig.pageBacks)
                }
            }
        }
    }

    @Test
    fun refusalResistsAndReturnsWithoutCommitting() {
        for (phone in PHONES) {
            runComposeUiTest {
                val rig = host(canClose = false)
                val frames = play(rig, BackFixture.load("$phone/handler-commit"))
                assertTrue(frames.max() in 1f..(48f * density.density), "$phone did not resist")
                assertEquals(0f, rig.drawn)
                assertEquals(0, rig.commits)
                assertEquals(0, rig.closes)
                assertEquals(1, rig.refusals)
                assertEquals(1, rig.cancels)
            }
        }
    }

    private fun ComposeUiTest.hold(rig: Rig) {
        rig.input.dispatch(event(BackFixture.Phase.STARTED, 0f))
        frame()
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.65f))
        repeat(5) { frame() }
        assertTrue(rig.drawn > 5f)
    }

    @Test
    fun lifecycleStopCancelsAHeldGestureAndIgnoresItsLateCommit() = runComposeUiTest {
        val rig = host()
        hold(rig)
        runOnUiThread { rig.owner.lifecycle.currentState = Lifecycle.State.CREATED }
        repeat(45) { frame() }
        assertEquals(0f, rig.drawn)
        assertEquals(1, rig.cancels)
        runOnUiThread { rig.owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        frame()
        rig.input.back()
        repeat(45) { frame() }
        assertEquals(0, rig.commits)
        assertEquals(0, rig.closes)
        assertEquals(0, rig.pageBacks)
        play(rig, BackFixture.load("PJZ110/handler-fling"))
        assertEquals(1, rig.commits)
        assertEquals(1, rig.closes)
    }

    @Test
    fun disablingDuringAGestureCancelsAndReturnsToRest() = runComposeUiTest {
        val rig = host()
        hold(rig)
        rig.open.value = false
        repeat(45) { frame() }
        assertEquals(0f, rig.drawn)
        assertEquals(1, rig.cancels)
        rig.open.value = true
        frame()
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.9f))
        rig.input.back()
        repeat(45) { frame() }
        assertEquals(0f, rig.drawn)
        assertEquals(0, rig.commits)
        assertEquals(0, rig.pageBacks)
        play(rig, BackFixture.load("PJZ110/handler-fling"))
        assertEquals(1, rig.closes)
    }

    @Test
    fun navigationevent111KeepsADisabledGestureSoTheLayerMustCancelIt() = runComposeUiTest {
        val input = TestBack()
        val enabled = mutableStateOf(true)
        lateinit var state: NavigationEventState<NavigationEventInfo>
        var cancels = 0
        var commits = 0
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(input)
                onDispose { dispatcher.removeInput(input) }
            }
            state = rememberNavigationEventState(NavigationEventInfo.None)
            NavigationBackHandler(state, isBackEnabled = enabled.value, onBackCancelled = { cancels++ }, onBackCompleted = { commits++ })
        }
        mainClock.autoAdvance = false
        frame()
        input.dispatch(event(BackFixture.Phase.STARTED, 0f))
        input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.65f))
        enabled.value = false
        frame()
        assertEquals(0, cancels)
        assertTrue(state.transitionState is NavigationEventTransitionState.InProgress)
        input.back()
        assertEquals(1, commits)
    }

    @Test
    fun scrubTakesARunningOpenAndReplaysFiveCancelsWithoutStillFramesOrOvershoot() {
        for (phone in PHONES) {
            runComposeUiTest {
                val rig = host(scrub = true)
                assertTrue(rig.settle.running, "the first swipe must catch the open")
                var previousValue = rig.drawn
                var previousProgress = 0f
                var previousGesture = 0
                var movingFrames = 0
                var stillFrames = 0
                val frames = play(rig, BackFixture.load("$phone/handler-cancel-5")) { progress, gesture ->
                    if (rig.back.active && gesture == previousGesture && progress != previousProgress) {
                        movingFrames++
                        if (abs(rig.drawn - previousValue) < 0.000001f) stillFrames++
                    }
                    previousValue = rig.drawn
                    previousProgress = progress
                    previousGesture = gesture
                }
                assertTrue(rig.tookRunningOpen)
                assertTrue(movingFrames > 20, "$phone did not exercise progress frames")
                assertEquals(0, stillFrames, "$phone drew still frames while progress moved")
                val overshootDp = (frames.max() - 1f).coerceAtLeast(0f) * TRAVEL / density.density
                assertTrue(overshootDp < 1f, "$phone overshot by $overshootDp dp")
                assertEquals(1f, rig.drawn, 0.0005f)
                assertEquals(5, rig.takes)
                assertEquals(5, rig.cancels)
                assertEquals(0, rig.commits)
                assertEquals(0, rig.pageBacks)
            }
        }
    }

    @Test
    fun aReturnRunsOnAcrossACancelAndAStartInOneFrame() {
        for (scrub in listOf(true, false)) {
            for (phone in PHONES) {
                runComposeUiTest {
                    val rig = host(scrub = scrub)
                    val label = "${if (scrub) "scrub" else "carry"} $phone"
                    val gestures = mutableListOf<Int>()
                    val frames = play(rig, BackFixture.load("$phone/handler-cancel-5")) { _, gesture -> gestures += gesture }
                    for (gesture in 2..5) {
                        val seam = gestures.indexOf(gesture)
                        val window = frames.subList(seam - 2, (seam + 8).coerceAtMost(frames.size))
                        val steps = window.zipWithNext { a, b -> b - a }
                        assertTrue(steps.none { abs(it) < 0.000001f }, "$label swipe $gesture stalls at the seam: $window")
                        assertTrue(steps[0] * steps[1] > 0f, "$label swipe $gesture turns back at the seam: $window")
                        assertTrue(steps.zipWithNext().count { (a, b) -> a * b < 0f } <= 1, "$label swipe $gesture reverses at the seam: $window")
                    }
                }
            }
        }
    }

    @Test
    fun scrubCommitHandsTheDrawnValueAndReleaseSpeedToItsRestingSettle() = runComposeUiTest {
        val rig = host(scrub = true)
        rig.input.dispatch(event(BackFixture.Phase.STARTED, 0f))
        frame()
        for (step in 1..12) {
            rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, step * 0.04f))
            frame()
        }
        val drawn = rig.drawn
        rig.input.back()
        assertEquals(drawn, rig.handoff, 0.000001f)
        assertTrue(rig.handoffSpeed < 0f, "the close must keep the swipe's speed")
        assertFalse(rig.back.active)
        assertEquals(1, rig.commits)
        repeat(45) { frame() }
        assertEquals(0f, rig.drawn, 0.0005f)
        assertEquals(0, rig.closes, "scrub's own Settle owns its arrival")
    }

    @Test
    fun scrubButtonBackTakesTheRunningOpenWithoutLosingItsValueOrSpeed() = runComposeUiTest {
        val rig = host(scrub = true)
        val value = rig.settle.value
        val speed = rig.settle.velocity
        assertTrue(rig.settle.running)
        rig.input.back()
        assertEquals(value, rig.handoff)
        assertEquals(speed, rig.handoffSpeed)
        repeat(45) { frame() }
        assertEquals(0f, rig.drawn, 0.0005f)
        assertEquals(1, rig.commits)
    }

    @Test
    fun aLayerCanReopenWithoutReaddingItsHandler() = runComposeUiTest {
        val rig = host()
        play(rig, BackFixture.load("PJZ110/handler-fling"))
        assertEquals(1, rig.closes)
        rig.open.value = false
        frame()
        rig.open.value = true
        repeat(2) { frame() }
        assertEquals(0f, rig.drawn)
        play(rig, BackFixture.load("23021RAAEG/handler-fling"))
        assertEquals(2, rig.closes)
        assertEquals(2, rig.commits)
    }

    @Test
    fun aProgrammaticCloseBeforeTheHandlerMountsStillArrivesOnce() = runComposeUiTest {
        val rig = host(initiallyClosing = true)
        repeat(45) { frame() }
        assertEquals(TRAVEL, rig.drawn)
        assertEquals(1, rig.closes)
        assertEquals(0, rig.commits)
    }

    @Test
    fun aScrubPulledAndReturnedToTheEdgeAtOnceStaysBelowRest() = runComposeUiTest {
        val rig = host(scrub = true)
        repeat(45) { frame() }
        rig.input.dispatch(event(BackFixture.Phase.STARTED, 0f))
        frame()
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.4f))
        frame()
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0f))
        val frames = List(20) {
            frame()
            rig.drawn
        }
        assertTrue(frames.max() <= 1f, "the scrub passed rest: $frames")
    }

    @Test
    fun aCarryPulledBackToTheEdgeAndCommittedClosesWithoutRisingAboveRest() = runComposeUiTest {
        val rig = host()
        rig.input.dispatch(event(BackFixture.Phase.STARTED, 0f))
        frame()
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.9f))
        repeat(4) { frame() }
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0f))
        frame()
        rig.input.dispatch(event(BackFixture.Phase.COMPLETED, 0f))
        val frames = List(30) {
            frame()
            rig.drawn
        }
        assertTrue(frames.min() > -1f, "the close rose above rest: $frames")
        assertEquals(TRAVEL, rig.drawn)
        assertEquals(1, rig.closes)
    }

    @Test
    fun aCarryFlungToTheEndAndCancelledReturnsWithoutPassingTheEnd() = runComposeUiTest {
        val rig = host()
        rig.input.dispatch(event(BackFixture.Phase.STARTED, 0f))
        frame()
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.17f))
        repeat(5) { frame() }
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.5f))
        rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, 0.9f))
        repeat(2) { frame() }
        rig.input.dispatch(event(BackFixture.Phase.CANCELLED, 0f))
        val frames = List(30) {
            frame()
            rig.drawn
        }
        assertTrue(frames.max() < TRAVEL + 1f, "the return passed the end: $frames")
        assertEquals(0f, rig.drawn)
        assertEquals(1, rig.cancels)
    }

    @Test
    fun twitchyBackGesturesLandOnRestOrClosedAndNeverPassThem() {
        for (scrub in listOf(true, false)) {
            runComposeUiTest {
                val rig = host(scrub = scrub)
                val random = Random(TWITCHY_SEED)
                val label = if (scrub) "scrub" else "carry"
                val dp = density.density
                fun travelled() = if (scrub) (1f - rig.drawn) * TRAVEL else rig.drawn
                val log = mutableListOf<String>()
                fun step(frames: Int) = repeat(frames) {
                    frame()
                    assertTrue(travelled() in -dp..TRAVEL + dp, "$label passed rest or closed at ${travelled()} after ${log.takeLast(4)}")
                }
                fun settled() = !rig.back.active && !rig.back.moving && !(scrub && rig.settle.running)
                var cancels = 0
                var commits = 0
                repeat(TWITCHY_GESTURES) { gesture ->
                    val button = random.nextInt(BUTTON_ONE_IN) == 0
                    var progress = 0f
                    if (!button) {
                        rig.input.dispatch(event(BackFixture.Phase.STARTED, 0f))
                        repeat(1 + random.nextInt(MAX_PROGRESS_STEPS)) {
                            val frames = random.nextInt(MAX_STEP_FRAMES + 1)
                            step(frames)
                            val reach = MAX_FINGER_PER_FRAME * frames.coerceAtLeast(1)
                            progress = (progress + reach * (random.nextFloat() * 2f - 0.8f)).coerceIn(0f, 1f)
                            rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, progress))
                        }
                        step(random.nextInt(MAX_STEP_FRAMES + 1))
                    }
                    val commit = button || random.nextInt(COMMIT_ONE_IN) == 0
                    if (!commit) {
                        while (progress > 0f) {
                            progress = if (progress < 0.005f) 0f else progress * SYSTEM_RETURN_PER_FRAME
                            rig.input.dispatch(event(BackFixture.Phase.PROGRESSED, progress))
                            step(1)
                        }
                    }
                    log += "$gesture ${if (button) {
                        "button"
                    } else if (commit) {
                        "commit"
                    } else {
                        "cancel"
                    }}"
                    if (commit) {
                        commits++
                        rig.input.back()
                        step(SETTLE_FRAMES)
                        assertEquals(TRAVEL, travelled(), 0.5f, "$label did not close after ${log.takeLast(4)}, page backs ${rig.pageBacks}")
                        rig.open.value = false
                        frame()
                        rig.open.value = true
                        if (scrub) runOnUiThread { rig.settle.settle(1f) }
                        step(REOPEN_FRAMES + random.nextInt(MAX_WAIT_FRAMES))
                        if (!scrub) assertEquals(0f, travelled(), "$label did not reopen at rest")
                    } else {
                        cancels++
                        rig.input.dispatch(event(BackFixture.Phase.CANCELLED, 0f))
                        step(random.nextInt(MAX_WAIT_FRAMES))
                    }
                    if (settled()) assertEquals(0f, travelled(), 0.5f, "$label rests off its place after ${log.takeLast(4)}")
                }
                step(SETTLE_FRAMES)
                assertEquals(0f, travelled(), 0.5f, "$label did not return to rest")
                assertEquals(cancels, rig.cancels)
                assertEquals(commits, rig.commits)
                assertEquals(if (scrub) 0 else commits, rig.closes)
                assertEquals(0, rig.pageBacks)
            }
        }
    }

    private companion object {
        const val TWITCHY_SEED = 1118
        const val TWITCHY_GESTURES = 120
        const val BUTTON_ONE_IN = 10
        const val COMMIT_ONE_IN = 5
        const val MAX_PROGRESS_STEPS = 8
        const val MAX_STEP_FRAMES = 3
        const val MAX_FINGER_PER_FRAME = 0.15f
        const val SYSTEM_RETURN_PER_FRAME = 0.62f
        const val MAX_WAIT_FRAMES = 20
        const val SETTLE_FRAMES = 60
        const val REOPEN_FRAMES = 2
        const val TRAVEL = 300f
        val PHONES = listOf("PJZ110", "23021RAAEG")
        fun event(phase: BackFixture.Phase, progress: Float) = BackFixture.Event(phase, progress, NavigationEvent.EDGE_LEFT, 0f, 0L)
    }
}
