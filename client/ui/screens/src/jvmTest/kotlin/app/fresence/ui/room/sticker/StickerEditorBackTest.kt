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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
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
import app.fresence.uikit.BackHandler
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.captureToImage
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
class StickerEditorBackTest {
    private class Rig(fromPad: Boolean) {
        val input = TestBack()
        val shown = mutableStateOf(true)
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = if (fromPad) StickerStage.PAD else StickerStage.EDITOR)
        var slotLift = 0f
        var read: () -> Float = { slotLift }
        val drawn: Float get() = read()
        var closed = 0
        var pageBacks = 0
        var height = 0f
        val editor: Boolean get() = shown.value && (draft.handoff.stage == StickerStage.EDITOR || draft.handoff.editorClosing)
    }

    private fun ComposeUiTest.host(fromPad: Boolean = false): Rig {
        mainClock.autoAdvance = false
        val rig = Rig(fromPad)
        setContent {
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
                                Modifier.size(360.dp, 760.dp).drawWithContent {
                                    drawContent()
                                    rig.slotLift = rig.draft.handoff.slotLift()
                                },
                            ) {
                                if (rig.shown.value) {
                                    StickerDraftLayers(
                                        rig.draft,
                                        onStick = { _, _ -> true },
                                        onClose = {
                                            rig.closed++
                                            if (fromPad) rig.shown.value = false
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
        mainClock.advanceTimeBy(1500)
        if (fromPad) {
            val at = onNodeWithContentDescription("Pink paper").fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput {
                down(at)
                up()
            }
            mainClock.advanceTimeBy(2000)
            assertFalse(rig.draft.handoff.torn)
        }
        val top = onAllNodesWithTag("sticker-handle").fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: 0f
        rig.height = 760f * density.density - top
        if (!fromPad) {
            fun areaTop() = onNodeWithTag("sticker-area").fetchSemanticsNode().positionInRoot.y
            val rest = areaTop()
            rig.read = { areaTop() - rest }
        }
        assertEquals(0f, rig.drawn, 0.01f)
        return rig
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.play(rig: Rig, phone: String, kind: String, beforeCommit: () -> Unit = {}): List<Float> {
        val events = BackFixture.load("$phone/handler-$kind").events
        val frames = mutableListOf<Float>()
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        events.forEach { event ->
            val group = groups.lastOrNull()
            if (group != null && event.atMillis - group.first().atMillis < 8) group += event else groups += mutableListOf(event)
        }
        groups.forEachIndexed { at, group ->
            group.forEach {
                if (it.phase == BackFixture.Phase.COMPLETED) beforeCommit()
                rig.input.dispatch(it)
            }
            frame()
            if (rig.editor) frames += rig.drawn
            val next = groups.getOrNull(at + 1)
            if (next != null) {
                repeat(((next.first().atMillis - group.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) {
                    frame()
                    if (rig.editor) frames += rig.drawn
                }
            }
        }
        return frames
    }

    @Test
    fun noPadCommitContinuesDownBeforeClosing() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling", "button")) {
                runComposeUiTest {
                    val rig = host()
                    play(rig, phone, kind)
                    val released = rig.drawn
                    val after = mutableListOf<Float>()
                    repeat(60) {
                        if (rig.editor) after += rig.drawn
                        if (rig.closed > 0) assertTrue(rig.drawn >= rig.height - 1f, "closed while still on screen")
                        frame()
                    }
                    assertTrue(released >= rig.height - 1f || after.isNotEmpty(), "$phone/$kind removed the editor on release")
                    if (released < rig.height - 1f) {
                        assertTrue(after.size > 2, "$phone/$kind vanished in one frame")
                        assertTrue(after.last() > released + 1f, "$phone/$kind did not carry off after release: $after")
                    }
                    assertTrue(after.zipWithNext().all { (a, b) -> b >= a - 0.5f }, "$phone/$kind reversed after release: $after")
                    assertEquals(1, rig.closed)
                    assertEquals(0, rig.pageBacks)
                }
            }
        }
    }

    @Test
    fun cancelsReturnTheRealEditorAndKeepThePadUnchanged() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                for (fromPad in listOf(false, true)) {
                    runComposeUiTest {
                        val rig = host(fromPad)
                        val frames = play(rig, phone, kind)
                        repeat(65) { frame() }
                        assertTrue(frames.max() > 5f, "$phone/$kind/$fromPad did not preview")
                        assertEquals(0f, rig.drawn, 0.01f)
                        assertEquals(1f, rig.draft.handoff.rise.value)
                        assertEquals(StickerStage.EDITOR, rig.draft.handoff.stage)
                        assertTrue(rig.editor)
                        assertEquals(0, rig.closed)
                        assertEquals(0, rig.pageBacks)
                        if (fromPad) assertEquals(PadPhase.FLIGHT, rig.draft.handoff.pad?.phase)
                    }
                }
            }
        }
    }

    @Test
    fun padCommitAndButtonCarryOffAndEnableThePadAtCommit() {
        for (phone in PHONES) {
            for (kind in listOf("fling", "button")) {
                runComposeUiTest {
                    val rig = host(true)
                    play(rig, phone, kind)
                    val pad = assertNotNull(rig.draft.handoff.pad)
                    assertEquals(PadPhase.PADS, pad.phase, "$phone/$kind enabled the pad too late")
                    assertTrue(rig.editor, "$phone/$kind has no closing snapshot")
                    val released = rig.drawn
                    repeat(3) {
                        frame()
                        (0..3).forEach { i ->
                            assertEquals(1f, pad.popScale(i), "$phone/$kind popped pad $i again at commit")
                            assertEquals(1f, pad.popAlpha(i, resting = true), "$phone/$kind faded pad $i in again at commit")
                        }
                    }
                    assertTrue(rig.drawn > released, "$phone/$kind did not carry downward after release")
                    repeat(65) { frame() }
                    assertEquals(StickerStage.PAD, rig.draft.handoff.stage)
                    assertEquals(PadPhase.PADS, pad.phase)
                    assertEquals(0f, rig.draft.handoff.rise.value)
                    assertFalse(rig.editor)
                    assertEquals(0, rig.closed)
                    assertEquals(0, rig.pageBacks)
                }
            }
        }
    }

    @Test
    fun aSecondBackDuringThePadCloseReachesThePad() {
        for (phone in PHONES) {
            for (kind in listOf("fling", "button")) {
                runComposeUiTest {
                    val rig = host(true)
                    play(rig, phone, kind)
                    assertTrue(rig.editor)
                    rig.input.back()
                    frame()
                    assertEquals(PadPhase.CLOSING, rig.draft.handoff.pad?.phase)
                    assertEquals(0, rig.pageBacks)
                    repeat(65) { frame() }
                    assertEquals(1, rig.closed)
                    assertEquals(0, rig.pageBacks)
                }
            }
        }
    }

    @Test
    fun theTornFlightResistsBackAndStaysOpen() {
        for (phone in PHONES) {
            runComposeUiTest {
                val rig = host(fromPad = true)
                rig.draft.handoff.sheet = SheetAt.TO_EDITOR
                frame()
                val frames = play(rig, phone, "commit")
                repeat(65) { frame() }
                assertTrue(frames.max() in 1f..(48f * density.density), "$phone did not rubber: ${frames.max()}")
                assertEquals(0f, rig.drawn, 0.01f)
                assertEquals(StickerStage.EDITOR, rig.draft.handoff.stage)
                assertEquals(0, rig.closed)
                assertEquals(0, rig.pageBacks)
            }
        }
    }

    @Test
    fun backWhileTheStickerFliesToTheCardDoesNotLeaveThePage() = runComposeUiTest {
        val rig = host()
        assertTrue(rig.draft.write("hi"))
        frame()
        onNodeWithText("Stick").performClick()
        frame()
        assertEquals(0, rig.closed)
        rig.input.back()
        frame()
        assertEquals(0, rig.pageBacks, "back during the flight left the page under the editor")
    }

    @Test
    fun thePadIsVisibleButInertBeforeCommitWithoutAPopOnRelease() = runComposeUiTest {
        val rig = host(true)
        var before: ImageBitmap? = null
        play(rig, "23021RAAEG", "commit", beforeCommit = {
            assertTrue(rig.drawn >= rig.height - 1f, "the editor did not leave before release")
            assertEquals(StickerStage.EDITOR, rig.draft.handoff.stage)
            assertEquals(PadPhase.FLIGHT, rig.draft.handoff.pad?.phase)
            assertTrue(assertNotNull(rig.draft.handoff.padReveal).invoke() > 0.99f)
            onNodeWithContentDescription("Pink paper").assertDoesNotExist()
            before = onRoot().captureToImage()
        })
        val a = assertNotNull(before).toPixelMap()
        val b = onRoot().captureToImage().toPixelMap()
        var maxChange = 0f
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                maxChange = maxOf(maxChange, abs(a[x, y].red - b[x, y].red), abs(a[x, y].green - b[x, y].green), abs(a[x, y].blue - b[x, y].blue))
            }
        }
        assertTrue(maxChange < 2f / 255f, "the tray or dim popped at commit: max channel change $maxChange")
        assertEquals(StickerStage.PAD, rig.draft.handoff.stage)
        assertEquals(PadPhase.PADS, rig.draft.handoff.pad?.phase)
        assertEquals(0, rig.pageBacks)
    }

    companion object {
        private val PHONES = listOf("23021RAAEG", "PJZ110")
    }
}
