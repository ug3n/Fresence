package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.model.GridPoint
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.BackHandler
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString.Companion.toByteString
import org.jetbrains.compose.resources.Font
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StickerEditorBackTest {
    private class Rig(continued: Continued? = null) {
        val input = TestBack()
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", continued = continued)
        var read: () -> Float = { 0f }
        val drawn: Float get() = read()
        var closed = 0
        var pageBacks = 0
        var height = 0f
    }

    private fun ComposeUiTest.host(continued: Continued? = null): Rig {
        mainClock.autoAdvance = false
        val rig = Rig(continued)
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
                            Box(Modifier.size(360.dp, 760.dp)) {
                                StickerDraftLayers(rig.draft, onStick = { _, _ -> true }, onClose = { rig.closed++ })
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(1500)
        fun areaTop() = onNodeWithTag("sticker-area").fetchSemanticsNode().positionInRoot.y
        val rest = areaTop()
        rig.height = 760f * density.density
        rig.read = { areaTop() - rest }
        assertEquals(0f, rig.drawn, 0.01f)
        return rig
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.play(rig: Rig, phone: String, kind: String): List<Float> {
        val events = BackFixture.load("$phone/handler-$kind").events
        val frames = mutableListOf<Float>()
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        events.forEach { event ->
            val group = groups.lastOrNull()
            if (group != null && event.atMillis - group.first().atMillis < 8) group += event else groups += mutableListOf(event)
        }
        groups.forEachIndexed { at, group ->
            group.forEach { rig.input.dispatch(it) }
            frame()
            frames += rig.drawn
            val next = groups.getOrNull(at + 1)
            if (next != null) {
                repeat(((next.first().atMillis - group.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) {
                    frame()
                    frames += rig.drawn
                }
            }
        }
        return frames
    }

    @Test
    fun commitContinuesDownBeforeClosing() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling", "button")) {
                runComposeUiTest {
                    val rig = host()
                    play(rig, phone, kind)
                    val released = rig.drawn
                    val after = mutableListOf<Float>()
                    repeat(60) {
                        after += rig.drawn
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
    fun cancelsReturnTheEditorAndKeepItOpen() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                runComposeUiTest {
                    val rig = host()
                    val frames = play(rig, phone, kind)
                    repeat(65) { frame() }
                    assertTrue(frames.max() > 5f, "$phone/$kind did not preview")
                    assertEquals(0f, rig.drawn, 0.01f)
                    assertEquals(0, rig.closed)
                    assertEquals(0, rig.pageBacks)
                }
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

    private val theirs = Sticker(
        id = ByteArray(STICKER_ID_BYTES).toByteString(),
        paper = Paper.PAPER_PINK,
        items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("lunch?", 500, 400, 120))),
    )

    private fun ComposeUiTest.paper() = onNodeWithTag("sticker-paper").fetchSemanticsNode().boundsInRoot

    @Test
    fun aPaperTakenFromTheViewerGoesBackToItsPlaceThereWithTheDrawingKept() = runComposeUiTest {
        val from = Rect(Offset(180f, 300f), 80f)
        val rig = host(Continued("Theo", theirs, from, 0f))
        val rest = paper()
        assertTrue(rest.width > from.width && rest.top > from.top, "the paper rests at $rest")
        assertEquals(1f, rig.draft.arrival(), 0.001f)
        rig.draft.addStroke(listOf(GridPoint(100, 900), GridPoint(900, 900)))
        frame()

        runOnUiThread { rig.input.back() }
        val way = buildList {
            repeat(120) {
                if (rig.closed == 0) add(paper())
                frame()
            }
        }

        assertEquals(1, rig.closed)
        assertEquals(0, rig.pageBacks)
        assertTrue(way.size > 5, "the paper went back in ${way.size} frames")
        assertTrue((way.last().center - from.center).getDistance() < 2f, "the paper ended at ${way.last()}, not at $from")
        assertEquals(from.width, way.last().width, 2f)
        assertTrue(way.zipWithNext().all { (a, b) -> (b.center - a.center).getDistance() < 60f }, "the paper jumped: $way")
        assertEquals(1, rig.draft.kept?.items?.size)
    }

    @Test
    fun aSwipeBackLetGoEarlyLeavesThePaperInTheEditor() = runComposeUiTest {
        val rig = host(Continued("Theo", theirs, Rect(Offset(180f, 300f), 80f), 0f))
        val rest = paper()
        play(rig, PHONES.first(), "cancel-late")
        repeat(90) { frame() }

        assertEquals(rest, paper())
        assertEquals(0, rig.closed)
    }

    companion object {
        private val PHONES = listOf("23021RAAEG", "PJZ110")
    }
}
