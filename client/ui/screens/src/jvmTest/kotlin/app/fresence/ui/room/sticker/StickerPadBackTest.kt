package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import org.jetbrains.compose.resources.Font
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StickerPadBackTest {
    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private class Rig {
        val input = TestBack()
        val owner = Owner()
        val shown = mutableStateOf(true)
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD)
        val pad: StickerPad get() = assertNotNull(draft.handoff.pad)
        var drawn = 0f
        var shade = 0f
        var arrival = 0f
        var closed = 0
        var pageBacks = 0
        var pilfered = false
    }

    private fun ComposeUiTest.host(opening: Boolean = false): Rig {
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
                                Box(
                                    Modifier.size(360.dp, 760.dp).pointerInput(rig) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (rig.pilfered && !it.pressed) it.consume() }
                                            }
                                        }
                                    }.drawWithContent {
                                        drawContent()
                                        rig.draft.handoff.pad?.let {
                                            rig.drawn = it.trayShift
                                            rig.shade = it.scrimCard()
                                        }
                                    },
                                ) {
                                    if (rig.shown.value) {
                                        StickerDraftLayers(
                                            rig.draft,
                                            onStick = { _, _ -> true },
                                            onClose = {
                                                rig.arrival = rig.pad.trayShift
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
        mainClock.advanceTimeBy(if (opening) 64 else 1500)
        waitForIdle()
        return rig
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.play(rig: Rig, phone: String, kind: String, skipStart: Boolean = false, beforeCommit: () -> Unit = {}): List<Float> {
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        BackFixture.load("$phone/handler-$kind").events.drop(if (skipStart) 1 else 0).forEach { event ->
            val group = groups.lastOrNull()
            if (group != null && event.atMillis - group.first().atMillis < 8) group += event else groups += mutableListOf(event)
        }
        val frames = mutableListOf<Float>()
        groups.forEachIndexed { at, group ->
            group.forEach {
                if (it.phase == BackFixture.Phase.COMPLETED) beforeCommit()
                rig.input.dispatch(it)
            }
            frame()
            if (rig.shown.value) frames += rig.drawn
            val next = groups.getOrNull(at + 1)
            if (next != null) {
                repeat(((next.first().atMillis - group.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) {
                    frame()
                    if (rig.shown.value) frames += rig.drawn
                }
            }
        }
        return frames
    }

    @Test
    fun commitCarriesTheTrayOffBeforeClosingOnceAndDisablesPadsAtRelease() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling", "button")) {
                runComposeUiTest {
                    val rig = host()
                    val pad = rig.pad
                    val travel = pad.trayHeight
                    var released = 0f
                    play(rig, phone, kind) { released = rig.drawn }
                    val after = mutableListOf(released)
                    if (rig.shown.value) {
                        assertEquals(PadPhase.CLOSING, pad.phase)
                        assertFalse(pad.tap(1), "$phone/$kind accepted a tap after commit")
                    }
                    repeat(65) {
                        if (rig.shown.value) after += rig.drawn
                        frame()
                    }
                    if (released < travel - 1f) {
                        assertTrue(after.size > 2, "$phone/$kind removed the tray on release: $after")
                        assertTrue(after.last() > released + 1f, "$phone/$kind did not carry off: $after")
                    }
                    assertTrue(after.zipWithNext().all { (a, b) -> b >= a - 0.5f }, "$phone/$kind reversed: $after")
                    assertTrue(after.all { it < travel + 1f }, "$phone/$kind overshot: $after")
                    assertEquals(travel, rig.arrival, 0.5f, "$phone/$kind closed before arrival")
                    assertEquals(1, rig.closed)
                    assertEquals(0, rig.pageBacks)
                    assertEquals(StickerStage.PAD, rig.draft.handoff.stage)
                }
            }
        }
    }

    @Test
    fun cancelsReturnTheTrayAndKeepAllPadsAndTheDraft() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                runComposeUiTest {
                    val rig = host()
                    val pad = rig.pad
                    val pads = (0..3).map { pad.pad(it) }
                    val paper = rig.draft.paper
                    val frames = play(rig, phone, kind)
                    repeat(65) { frame() }
                    assertTrue(frames.max() > 5f, "$phone/$kind did not preview")
                    assertEquals(0f, rig.drawn, 0.01f)
                    assertEquals(0.6f, rig.shade, 0.01f)
                    assertEquals(pads, (0..3).map { pad.pad(it) })
                    assertEquals(paper, rig.draft.paper)
                    assertEquals(PadPhase.PADS, pad.phase)
                    assertEquals(-1, pad.active)
                    assertFalse(pad.torn)
                    assertFalse(pad.flying)
                    assertEquals(0, rig.closed)
                    assertEquals(0, rig.pageBacks)
                    listOf("Yellow paper", "Pink paper", "Blue paper", "Green paper").forEach { onNodeWithContentDescription(it).assertExists() }
                }
            }
        }
    }

    @Test
    fun aSwipeDuringTheOpenTakesTheDrawnPoseAndCancelEndsAtRest() {
        for (phone in PHONES) {
            runComposeUiTest {
                val rig = host(opening = true)
                val pad = rig.pad
                assertTrue(pad.trayIn.isRunning)
                val before = rig.drawn
                assertTrue(before > 1f)
                val start = BackFixture.load("$phone/handler-cancel-late").events.first()
                rig.input.dispatch(start)
                frame()
                assertTrue(abs(rig.drawn - before) < pad.trayHeight / 3f, "$phone jumped at take: $before to ${rig.drawn}")
                assertFalse(pad.trayIn.isRunning)
                play(rig, phone, "cancel-late", skipStart = true)
                repeat(65) { frame() }
                assertEquals(0f, rig.drawn, 0.01f)
                assertEquals(1f, pad.trayIn.value)
                assertEquals(PadPhase.PADS, pad.phase)
                assertEquals(0, rig.closed)
            }
        }
    }

    @Test
    fun screenOffDuringAHoldReturnsThePadAndIgnoresTheLateRelease() {
        for (phone in PHONES) {
            runComposeUiTest {
                val rig = host()
                val input = BackFixture.load("$phone/handler-commit").events
                rig.input.dispatch(input.first())
                frame()
                input.filter { it.phase == BackFixture.Phase.PROGRESSED }.take(6).forEach {
                    rig.input.dispatch(it)
                    frame()
                }
                assertTrue(rig.drawn > 1f)
                runOnUiThread { rig.owner.lifecycle.currentState = Lifecycle.State.CREATED }
                repeat(65) { frame() }
                assertEquals(0f, rig.drawn, 0.01f)
                runOnUiThread { rig.owner.lifecycle.currentState = Lifecycle.State.RESUMED }
                frame()
                rig.input.back()
                repeat(65) { frame() }
                assertEquals(0, rig.closed)
                assertEquals(PadPhase.PADS, rig.pad.phase)
                assertEquals(0, rig.pageBacks)
            }
        }
    }

    @Test
    fun anEdgeTouchTheSystemTakesForBackNeitherClosesNorTears() {
        for (phone in PHONES) {
            for (opening in listOf(false, true)) {
                for (onPad in listOf(false, true)) {
                    runComposeUiTest {
                        val rig = host(opening)
                        val at = if (onPad) rig.pad.pad(0).center else Offset(2f, rig.pad.area.height / 2f)
                        // On Android Compose answers ACTION_CANCEL with a consumed release; the desktop cancel() sends nothing.
                        rig.pilfered = true
                        onRoot().performTouchInput {
                            down(at)
                            up()
                        }
                        rig.pilfered = false
                        frame()
                        play(rig, phone, "cancel-late")
                        repeat(65) { frame() }
                        assertEquals(PadPhase.PADS, rig.pad.phase, "$phone/$opening/$onPad")
                        assertFalse(rig.draft.handoff.torn)
                        assertEquals(StickerStage.PAD, rig.draft.handoff.stage)
                        assertEquals(0f, rig.drawn, 0.01f)
                        assertEquals(0, rig.closed)
                        assertEquals(0, rig.pageBacks)
                    }
                }
            }
        }
    }

    @Test
    fun tappingOutsideAndSwipingDownOnTheScrimStillClose() {
        for (swipe in listOf(false, true)) {
            for (returning in listOf(false, true)) {
                runComposeUiTest {
                    val rig = host()
                    if (returning) {
                        val events = BackFixture.load("PJZ110/handler-cancel-late").events
                        rig.input.dispatch(events.first())
                        frame()
                        rig.input.dispatch(events.first { it.phase == BackFixture.Phase.PROGRESSED && it.progress > 0.5f })
                        frame()
                        rig.input.dispatch(events.last())
                        frame()
                        assertTrue(rig.pad.back.moving)
                    }
                    onRoot().performTouchInput {
                        down(Offset(30f, 60f))
                        if (swipe) moveTo(Offset(30f, 200f), 200)
                        up()
                    }
                    repeat(65) { frame() }
                    assertEquals(1, rig.closed)
                    assertEquals(0, rig.pageBacks)
                }
            }
        }
    }
}

private val PHONES = listOf("23021RAAEG", "PJZ110")
