package app.fresence.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Runner
import app.fresence.uikit.now
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class FresenceSheetBackTest {
    private fun runBare(testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) = runComposeUiTest(testTimeout = testTimeout) { block() }

    private class Rig {
        val back = TestBack()
        var dismisses = 0
        var refusals = 0
        var pageBacks = 0
        var layerBacks = 0
        val layerOpen = mutableStateOf(false)
        val shown = mutableStateOf(true)
        var sheetDispatcherIsParent = false
        var bodyCoords: LayoutCoordinates? = null
        lateinit var runner: Runner
    }

    private fun ComposeUiTest.host(dismissible: Boolean = true): Rig {
        val rig = Rig()
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                val parent = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                BackHandler { rig.pageBacks++ }
                Box(Modifier.fillMaxSize().background(Color.Blue).testTag("page"))
                rig.runner = rememberRunner(rememberCoroutineScope())
                Box(Modifier.fillMaxSize().testTag("screen_host")) { NoticeHost(rig.runner.notices) }
                WithRunner(rig.runner) {
                    if (rig.shown.value) {
                        FresenceSheet(
                            onDismiss = {
                                rig.dismisses++
                                rig.shown.value = false
                            },
                            dismissible = dismissible,
                            onRefuse = { rig.refusals++ },
                        ) {
                            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                            rig.sheetDispatcherIsParent = parent === dispatcher
                            DisposableEffect(dispatcher) {
                                dispatcher.addInput(rig.back)
                                onDispose { dispatcher.removeInput(rig.back) }
                            }
                            BackHandler(rig.layerOpen.value) {
                                rig.layerBacks++
                                rig.layerOpen.value = false
                            }
                            Box(Modifier.width(180.dp).height(240.dp).onGloballyPositioned { rig.bodyCoords = it }.testTag("body")) { Text("List sheet") }
                        }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        return rig
    }

    private fun ComposeUiTest.body(): Rect = onNodeWithTag("body").fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }

    private fun ComposeUiTest.play(rig: Rig, fixture: BackFixture): List<Rect> {
        val frames = mutableListOf<Rect>()
        fun frame() {
            mainClock.advanceTimeByFrame()
            if (rig.shown.value) frames += body()
            assertEquals(0, rig.pageBacks, "the page under the sheet took back")
        }
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        for (event in fixture.events) {
            val previous = groups.lastOrNull()
            if (previous != null && event.atMillis - previous.first().atMillis < 8) previous += event else groups += mutableListOf(event)
        }
        groups.forEachIndexed { at, events ->
            events.forEach(rig.back::dispatch)
            frame()
            val next = groups.getOrNull(at + 1)
            if (next != null) repeat(((next.first().atMillis - events.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) { frame() }
        }
        repeat(40) { frame() }
        return frames
    }

    private fun assertNoJump(frames: List<Rect>, label: String) {
        val steps = frames.zipWithNext { a, b -> abs(b.top - a.top) }
        steps.forEachIndexed { at, step ->
            val neighbours = max(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
            assertTrue(step <= frames.first().height * 0.03f || step <= 2f * neighbours, "$label jumps at $at: tops ${frames.map { it.top.roundToInt() }}")
        }
    }

    @Test
    fun commitAndFlingLeaveFromTheDrawnPoseWithoutScalingAndDismissOnce() {
        for (phone in phones) {
            for (kind in listOf("commit", "fling", "right-edge", "button")) {
                runBare {
                    val rig = host()
                    val before = body()
                    val page = onNodeWithTag("page").fetchSemanticsNode().boundsInWindow
                    val frames = play(rig, BackFixture.load("$phone/handler-$kind"))
                    assertTrue(frames.any { it.top > before.top + 5f }, "$phone/$kind never previewed")
                    frames.forEach { assertEquals(before.width, it.width, 0.1f, "sheet scaled horizontally") }
                    assertNoJump(frames, "$phone/$kind")
                    assertEquals(1, rig.dismisses)
                    assertEquals(page, onNodeWithTag("page").fetchSemanticsNode().boundsInWindow)
                    assertTrue(rig.sheetDispatcherIsParent, "desktop sheet changed dispatcher")
                }
            }
        }
    }

    @Test
    fun cancelReturnsWithoutScalingOrDismissingIncludingAStartDuringTheReturn() {
        for (phone in phones) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                runBare {
                    val rig = host()
                    val before = body()
                    val frames = play(rig, BackFixture.load("$phone/handler-$kind"))
                    assertTrue(frames.any { it.top > before.top + 5f })
                    assertNoJump(frames, "$phone/$kind")
                    assertEquals(before, body())
                    assertEquals(0, rig.dismisses)
                    assertEquals(0, rig.refusals)
                }
            }
        }
    }

    @Test
    fun aRefusingSheetResistsAndReturnsAndRefusesOnlyOnRelease() {
        for (phone in phones) {
            runBare {
                val rig = host(dismissible = false)
                val before = body()
                val recorded = BackFixture.load("$phone/handler-commit")
                val frames = play(rig, recorded)
                val distance = frames.maxOf { it.top } - before.top
                assertTrue(distance > 1f && distance < 48f * density.density, "resisted $distance px")
                assertEquals(before, body())
                assertEquals(0, rig.dismisses)
                assertEquals(1, rig.refusals)
            }
        }
    }

    @Test
    fun anInnerHandlerTakesTheGestureBeforeTheSheet() = runBare {
        val rig = host()
        val before = body()
        rig.layerOpen.value = true
        mainClock.advanceTimeByFrame()
        val frames = play(rig, BackFixture.load("PJZ110/handler-commit"))
        assertTrue(frames.all { it == before }, "sheet moved under an inner back handler")
        assertEquals(1, rig.layerBacks)
        assertEquals(0, rig.dismisses)
        play(rig, BackFixture.load("PJZ110/handler-button"))
        assertEquals(1, rig.dismisses)
    }

    private fun ComposeUiTest.copies(onScreen: Boolean = false): Int {
        val matcher = if (onScreen) hasText("Copied") and hasAnyAncestor(hasTestTag("screen_host")) else hasText("Copied")
        return onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).size
    }

    @Test
    fun aNoticeOnASheetLeavesWithItAndNeverShowsOnTheScreenOrTheNextSheet() {
        for (kind in listOf("commit", "button")) {
            runBare {
                val rig = host()
                rig.runner.tell("Copied")
                repeat(30) { mainClock.advanceTimeByFrame() }
                assertEquals(1, copies(), kind)
                for (event in BackFixture.load("PJZ110/handler-$kind").events) {
                    rig.back.dispatch(event)
                    mainClock.advanceTimeByFrame()
                    assertEquals(0, copies(onScreen = true), "$kind: the sheet notice hopped to the screen")
                }
                repeat(60) {
                    mainClock.advanceTimeByFrame()
                    assertEquals(0, copies(onScreen = true), "$kind: the sheet notice hopped to the screen")
                }
                assertEquals(1, rig.dismisses)
                assertEquals(0, copies(), kind)
                rig.shown.value = true
                repeat(60) { mainClock.advanceTimeByFrame() }
                assertEquals(0, copies(), "$kind: the next sheet brought the old notice back")
            }
        }
    }

    @Test
    fun aNoticeRaisedAsTheSheetLeavesShowsOnTheScreen() = runBare {
        val rig = host()
        BackFixture.load("PJZ110/handler-button").events.forEach(rig.back::dispatch)
        mainClock.advanceTimeByFrame()
        rig.runner.tell("Copied")
        repeat(60) { mainClock.advanceTimeByFrame() }
        assertEquals(1, rig.dismisses)
        assertEquals(1, copies(onScreen = true))
    }

    @Test
    fun aNoticeOnASheetStaysThroughACancelledBackSwipe() = runBare {
        val rig = host()
        rig.runner.tell("Copied")
        repeat(30) { mainClock.advanceTimeByFrame() }
        play(rig, BackFixture.load("PJZ110/handler-cancel-late"))
        assertEquals(0, rig.dismisses)
        assertEquals(1, copies())
        assertEquals(0, copies(onScreen = true))
    }

    @Test
    fun aTapOnTheScrimClosesTheSheetOnce() = runBare {
        val rig = host()
        mainClock.autoAdvance = true
        onNodeWithTag("body").performTouchInput { click(Offset(10f, -300f)) }
        waitUntil(timeoutMillis = 5000) { !rig.shown.value }
        assertEquals(1, rig.dismisses)
        assertEquals(0, rig.refusals)
    }

    @Test
    fun aCancelAboveZeroReturnsFromThePoseOnScreen() = runBare {
        val rig = host()
        val before = body()
        val events = BackFixture.load("PJZ110/handler-cancel-late").events
        val peak = events.indices.maxBy { events[it].progress }
        val frames = play(rig, BackFixture(events.take(peak + 1) + events.last()))
        assertNoJump(frames, "cancel above zero")
        assertEquals(before, body())
        assertEquals(0, rig.dismisses)
    }

    @Test
    fun twitchyTouchesAndBackGesturesLeaveTheSheetOpenOrDismissedNeverBetween() {
        val touches = twitchyTouches(TWITCHY_TOUCHES)
        runBare(testTimeout = twitchyTimeout(touches)) { twitchySheet(touches) }
    }

    private class Sample(val at: Long, val offset: Float)

    private fun ComposeUiTest.twitchySheet(touches: Int) {
        val rig = host()
        val dp = density.density
        val openTop = body().top
        val seed = twitchySeed(TWITCHY_SEED)
        val random = Random(seed)
        val window = onNodeWithTag("page").fetchSemanticsNode().size
        val sideGap = body().left - BODY_PADDING_DP * dp
        val sheet = Rect(sideGap, openTop - HANDLE_DP * dp, window.width - sideGap, window.height.toFloat())
        val hiddenAt = sheet.height
        val played = mutableMapOf<String, Int>()
        fun played(what: String) {
            played[what] = (played[what] ?: 0) + 1
        }
        val samples = mutableListOf<Sample>()
        val log = ArrayDeque<String>()
        fun note(what: String) {
            log.addLast(what)
            if (log.size > LOG_SIZE) log.removeFirst()
        }
        fun top() = rig.bodyCoords?.takeIf { it.isAttached }?.positionInRoot()?.y
        fun sample() {
            val top = top() ?: return
            assertTrue(top >= openTop - dp, "seed $seed: the sheet passed its place by ${openTop - top} px after $log")
            samples += Sample(mainClock.currentTime, top - openTop)
            if (samples.size > SAMPLE_KEEP) samples.removeFirst()
            assertEquals(0, rig.pageBacks, "seed $seed: the page under the sheet took back after $log")
        }
        fun frame() {
            mainClock.advanceTimeByFrame()
            sample()
        }
        fun idle() = samples.size >= IDLE_FRAMES && samples.takeLast(IDLE_FRAMES).let { last -> last.all { abs(it.offset - last.first().offset) < IDLE_BAND } }
        fun inPlace() = idle() && abs(samples.last().offset) < REST_TOLERANCE
        var backEvents = 0
        fun event(phase: BackFixture.Phase, progress: Float) {
            backEvents++
            samples.clear()
            rig.back.dispatch(BackFixture.Event(phase, progress, NavigationEvent.EDGE_LEFT, 0f, mainClock.currentTime))
        }
        var progress: Float? = null
        fun backStep() {
            val now = progress
            if (!rig.shown.value) {
                progress = null
                return
            }
            if (now == null) {
                if (random.nextInt(BACK_START_ONE_IN) != 0) return
                event(BackFixture.Phase.STARTED, 0f)
                progress = 0f
                note("back started")
                return
            }
            when (random.nextInt(BACK_END_ONE_IN)) {
                0 -> {
                    event(BackFixture.Phase.CANCELLED, 0f)
                    progress = null
                    played("back cancelled")
                    note("back cancelled at $now")
                }
                1 -> if (random.nextInt(BACK_COMMIT_ONE_IN) == 0) {
                    event(BackFixture.Phase.COMPLETED, now)
                    progress = null
                    played("back committed")
                    note("back committed at $now")
                }
                else -> {
                    val next = (now + (random.nextFloat() * 2f - 0.8f) * MAX_BACK_STEP).coerceIn(0f, 1f)
                    progress = next
                    event(BackFixture.Phase.PROGRESSED, next)
                    note("back progressed to $next")
                }
            }
        }
        fun finishBack() {
            var now = progress ?: return
            if (!rig.shown.value) {
                progress = null
                return
            }
            if (random.nextInt(BACK_COMMIT_ONE_IN) == 0) {
                event(BackFixture.Phase.COMPLETED, now)
                played("back committed")
                note("back committed at $now")
            } else {
                while (now > 0f && rig.shown.value) {
                    now = if (now < 0.005f) 0f else now * SYSTEM_RETURN_PER_FRAME
                    event(BackFixture.Phase.PROGRESSED, now)
                    frame()
                }
                if (rig.shown.value) event(BackFixture.Phase.CANCELLED, 0f)
                played("back cancelled")
                note("back cancelled")
            }
            progress = null
        }
        var opened = 0
        fun open() {
            if (!rig.shown.value) frame()
            rig.shown.value = true
            opened++
            samples.clear()
            repeat(RISE_FRAMES) { if (!inPlace()) frame() }
            assertEquals(openTop, top(), "seed $seed: the sheet did not rise to its place after $log, offsets ${samples.map { it.offset.toInt() }}")
        }
        open()
        repeat(touches) { touch ->
            if (!rig.shown.value) open()
            val caught = !inPlace() || progress != null
            if (caught) played("caught")
            val downAt = mainClock.currentTime
            val eventsBefore = backEvents
            var backTouched = progress != null
            val origin = if (random.nextInt(OUTSIDE_ONE_IN) == 0) null else sheet
            val gesture = twitch(onNodeWithTag("page"), random, sheet.height, origin) {
                if (progress != null || random.nextInt(BACK_TOUCH_ONE_IN) == 0) {
                    backStep()
                    backTouched = true
                }
                sample()
            }
            val upAt = mainClock.currentTime
            val release = (samples.lastOrNull()?.offset ?: 0f) / dp
            fun lastMs(ms: Long) = samples.filter { it.at >= downAt && upAt - it.at <= ms }
            val still = lastMs(STILL_MS).let { held ->
                held.isNotEmpty() && held.all { abs(it.offset - held.first().offset) <= STILL_PX * dp && it.offset > dp && it.offset < hiddenAt - dp }
            }
            val tapped = "tap of" in gesture.text
            val sweep = lastMs(SWEEP_MS)
            val sweeping = sweep.size >= 3 && sweep.all { it.offset > dp && it.offset < hiddenAt - dp } &&
                sweep.zipWithNext().let { steps -> steps.all { (a, b) -> b.offset > a.offset } || steps.all { (a, b) -> b.offset < a.offset } }
            val speed = if (sweeping) (sweep.last().offset - sweep.first().offset) / dp * 1000f / (sweep.last().at - sweep.first().at).coerceAtLeast(1) else 0f
            note("touch $touch ${gesture.text}")
            val what = "touch $touch of seed $seed, ${gesture.text}, let go at $release dp moving $speed dp/s, caught $caught, back $backTouched, after $log"
            if (backTouched) played("back during a touch")
            repeat(random.nextInt(0, TWITCHY_MAX_WAIT_FRAMES)) {
                frame()
                if (random.nextInt(BACK_WAIT_ONE_IN) == 0) backStep()
            }
            finishBack()
            if (idle()) repeat(SETTLE_FRAMES) { if (rig.shown.value && !inPlace()) frame() }
            if (rig.shown.value) {
                assertEquals(opened - 1, rig.dismisses, "$what dismissed twice or early")
                if (idle()) assertEquals(0f, samples.last().offset, REST_TOLERANCE, "$what rests off its place")
            } else {
                assertEquals(opened, rig.dismisses, "$what dismissed more or less than once")
            }
            val own = !caught && backEvents == eventsBefore && "second finger" !in gesture.text && sheet.contains(gesture.start)
            val expect = when {
                !own -> null
                sweeping && speed > FLICK_DP + FLICK_MARGIN -> Rest.DISMISSED
                sweeping && speed < -(FLICK_DP + FLICK_MARGIN) -> Rest.OPEN
                tapped -> Rest.OPEN
                still && release > hiddenAt / dp * HALF -> Rest.DISMISSED
                still && release < OPEN_BELOW_DP -> Rest.OPEN
                else -> null
            }
            if (expect != null) repeat(SETTLE_FRAMES) { if (rig.shown.value && !inPlace()) frame() }
            val landed = if (rig.shown.value) Rest.OPEN else Rest.DISMISSED
            if (expect != null) {
                assertEquals(expect, landed, what)
                played("landed $landed")
            }
        }
        repeat(SETTLE_FRAMES) { frame() }
        if (rig.shown.value) assertEquals(0f, top()!! - openTop, REST_TOLERANCE, "seed $seed: the sheet did not return to rest after $log")
    }

    private enum class Rest { OPEN, DISMISSED }

    private companion object {
        const val STILL_MS = 100L
        const val STILL_PX = 4f
        const val SWEEP_MS = 60L
        const val FLICK_DP = 125f
        const val FLICK_MARGIN = 60f
        const val OPEN_BELOW_DP = 48f
        const val HALF = 0.5f
        const val TWITCHY_SEED = 1118
        const val TWITCHY_TOUCHES = 150
        const val TWITCHY_MAX_WAIT_FRAMES = 45
        const val HANDLE_DP = 48f
        const val BODY_PADDING_DP = 24f
        const val LOG_SIZE = 4
        const val SAMPLE_KEEP = 64
        const val IDLE_FRAMES = 4
        const val IDLE_BAND = 0.01f
        const val REST_TOLERANCE = 0.5f
        const val RISE_FRAMES = 90
        const val SETTLE_FRAMES = 120
        const val OUTSIDE_ONE_IN = 10
        const val BACK_START_ONE_IN = 5
        const val BACK_END_ONE_IN = 6
        const val BACK_COMMIT_ONE_IN = 4
        const val BACK_TOUCH_ONE_IN = 10
        const val BACK_WAIT_ONE_IN = 6
        const val MAX_BACK_STEP = 0.3f
        const val SYSTEM_RETURN_PER_FRAME = 0.62f
        val phones = listOf("PJZ110", "23021RAAEG")
    }
}
