package app.fresence.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.media.ViewerEvent
import app.fresence.media.ViewerPhase
import app.fresence.media.on
import app.fresence.uikit.PhaseLog
import app.fresence.uikit.RestCheck
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.captureToImage
import app.fresence.uikit.chaos
import app.fresence.uikit.on
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TwitchyTest {
    private var touch = 0
    private val log = PhaseLog<ViewerPhase, ViewerEvent>({ phase, event -> phase.on(event) }) { "touch $touch" }

    private fun ViewerPhase.logged(event: ViewerEvent): ViewerPhase = on(event).also { log.record(event, this, it) }

    @Test
    fun aPhaseLogTheScreenAgreesWithPasses() {
        var phase: ViewerPhase = ViewerPhase.Closed
        phase = phase.logged(ViewerEvent.OpenAsked(1))
        phase = phase.logged(ViewerEvent.Landed)
        log.check { shown -> if (shown.fullScreen) null else "the tile" }
        log.check { "never asked again without a new entry" }
        assertEquals(ViewerPhase.Open(1), phase)
    }

    @Test
    fun aPhaseTheScreenDisagreesWithFailsAndNamesTheTouch() {
        touch = 7
        ViewerPhase.Closed.logged(ViewerEvent.OpenAsked(1)).logged(ViewerEvent.Landed)
        val failure = assertFailsWith<AssertionError> { log.check { "the tile" } }
        assertContains(failure.message.orEmpty(), "touch 7")
        assertContains(failure.message.orEmpty(), "the screen shows the tile")
    }

    @Test
    fun aTapOnABareSceneStillChangesTheStateAndTheNextCaptureIsTheFullFrameOfIt() = runComposeUiTest {
        var tapped by mutableStateOf(false)
        setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (tapped) Color.Red else Color.Blue)
                    .testTag("box")
                    .pointerInput(Unit) { detectTapGestures { tapped = true } },
            )
        }
        val size = onRoot().captureToImage().let { it.width to it.height }
        onNodeWithTag("box").performTouchInput { click() }
        mainClock.advanceTimeByFrame()
        assertTrue(tapped, "the tap reached the box")
        val after = onRoot().captureToImage()
        assertEquals(size, after.width to after.height)
        assertEquals(Color.Red, after.toPixelMap()[1, 1], "the capture after the block draws the new state")
    }

    @Test
    fun aCancelInjectedBelowTheDispatcherReachesThePointerInputAndNoTapFollows() = runComposeUiTest {
        var released: Boolean? = null
        var taps = 0
        setContent {
            Box(
                Modifier.size(100.dp).testTag("box").pointerInput(Unit) {
                    detectTapGestures(onPress = { released = tryAwaitRelease() }, onTap = { taps++ })
                },
            )
        }
        onNodeWithTag("box").performTouchInput { down(center) }
        waitForIdle()
        cancelTouch(onNodeWithTag("box"))
        waitForIdle()
        assertEquals(false, released, "the press ends without a release")
        assertEquals(0, taps)
        onNodeWithTag("box").performTouchInput { click() }
        waitForIdle()
        assertEquals(1, taps, "the next touch is a clean tap, not the tail of the cancelled one")
    }

    @Test
    fun aChaosRunWithCancelsEndsSomeTouchesInACancelAndNoneOfThemTaps() = runComposeUiTest {
        var taps = 0
        setContent {
            Box(
                Modifier.size(200.dp).testTag("box").pointerInput(Unit) { detectTapGestures(onTap = { taps++ }) },
            )
        }
        var cancelled = 0
        chaos(fixedSeed = 11, touches = 80, kinds = listOf("touch"), minPlayed = 0, cancels = true) {
            val before = taps
            val touch = twitch(onNodeWithTag("box"), reach = 120f)
            frame()
            if (touch.cancelled) {
                cancelled++
                assertEquals(before, taps, "${what()}: a cancelled touch taps")
            }
            played("touch")
            true
        }
        assertTrue(cancelled > 0, "some touches end in a cancel")
    }

    @Test
    fun aDragLeftAtRestFailsTheRunAndNamesTheCheck() = runComposeUiTest {
        setContent { Box(Modifier.size(100.dp).testTag("box")) }
        var dragging = false
        val failure = assertFailsWith<AssertionError> {
            chaos(fixedSeed = 3, touches = 5, kinds = listOf("touch"), rest = listOf(RestCheck("drag") { if (dragging) "offset 12" else null })) {
                dragging = touch == 2
                true
            }
        }
        assertContains(failure.message.orEmpty(), "touch 2")
        assertContains(failure.message.orEmpty(), "drag: offset 12")
    }

    @Test
    fun aTripleTheEdgeTableDoesNotGiveFailsAndNamesTheTouch() {
        touch = 3
        log.record(ViewerEvent.Landed, ViewerPhase.Closed, ViewerPhase.Open(0))
        val failure = assertFailsWith<AssertionError> { log.check { null } }
        assertContains(failure.message.orEmpty(), "touch 3: Landed took Closed to Open(page=0)")
    }
}
