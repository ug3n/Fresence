package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.model.GridPoint
import app.fresence.model.unpackStrokes
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.clip.after
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Runner
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import org.jetbrains.compose.resources.Font
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StickerEditorCancelTest {
    private class Rig {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        var pilfered = false
        lateinit var runner: Runner
        var open by mutableStateOf(true)
    }

    private fun ComposeUiTest.host(withNotices: Boolean = false, open: Boolean = true): Rig {
        mainClock.autoAdvance = false
        val rig = Rig().also { it.open = open }
        setContent {
            TileTime(DEMO_START, *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme(motionScheme = MotionScheme.expressive()) {
                    val font = Font(Res.font.material_symbols_rounded)
                    CompositionLocalProvider(LocalSymbolFamily provides remember(font) { FontFamily(font) }) {
                        WithRunner {
                            rig.runner = LocalRunner.current
                            Box(
                                Modifier.size(360.dp, 760.dp).pointerInput(rig) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (rig.pilfered && !it.pressed) it.consume() }
                                        }
                                    }
                                },
                            ) {
                                if (rig.open) StickerDraftLayers(rig.draft, onStick = { _, _ -> true }, onClose = {}, warmup = {})
                                if (withNotices) NoticeHost(rig.runner.notices)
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

    private fun ComposeUiTest.swipe(rig: Rig, cancelled: Boolean, from: Offset = Offset(0.2f, 0.5f), to: Offset = Offset(0.8f, 0.5f)) {
        rig.pilfered = cancelled
        onNodeWithTag(CANVAS).performTouchInput {
            down(Offset(width * from.x, height * from.y))
            moveTo(Offset(width * to.x, height * to.y))
            mainClock.advanceTimeBy(16)
            up()
        }
        rig.pilfered = false
        repeat(3) { frame() }
    }

    private fun StickerDraft.strokeCount(): Int = items.sumOf { item -> item.strokes?.let(::unpackStrokes)?.size ?: 0 }

    @Test
    fun theStickerEditorRetryNoticeSitsUnderTheHandleAndRetries() = runComposeUiTest {
        val rig = host(withNotices = true)
        var retried = 0
        rig.runner.offer("Could not send the sticker", "Retry", NoticeKind.ERROR) { retried++ }
        mainClock.advanceTimeBy(1000)
        val notice = onNodeWithTag(NOTICE_TAG).fetchSemanticsNode().boundsInRoot
        val handle = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot
        val canvas = onNodeWithTag(CANVAS).fetchSemanticsNode().boundsInRoot
        val sheet = onNodeWithTag("sticker-editor-sheet").fetchSemanticsNode().boundsInRoot
        assertTrue(notice.top >= handle.bottom, "notice $notice sits over the handle $handle")
        assertTrue(notice.bottom <= canvas.top, "notice $notice covers the canvas $canvas")
        assertTrue(notice.top >= sheet.top && notice.bottom <= sheet.bottom, "notice $notice is outside the sheet $sheet")
        onNodeWithText("Retry").performClick()
        mainClock.advanceTimeBy(1000)
        assertEquals(1, retried)
        onAllNodesWithTag(NOTICE_TAG).assertCountEquals(0)
    }

    @Test
    fun aNoticeShowingWhenTheStickerEditorOpensMovesUnderTheHandle() = runComposeUiTest {
        val rig = host(withNotices = true, open = false)
        rig.runner.tell("Copied")
        mainClock.advanceTimeBy(500)
        rig.open = true
        mainClock.advanceTimeBy(1000)
        val notices = onAllNodesWithTag(NOTICE_TAG).fetchSemanticsNodes()
        assertEquals(1, notices.size)
        val notice = notices.single().boundsInRoot
        val handle = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot
        val canvas = onNodeWithTag(CANVAS).fetchSemanticsNode().boundsInRoot
        val stick = onNodeWithText("Stick").fetchSemanticsNode().boundsInRoot
        assertTrue(notice.top >= handle.bottom, "notice $notice sits over the handle $handle")
        assertTrue(notice.bottom <= canvas.top, "notice $notice covers the canvas $canvas")
        assertTrue(notice.bottom <= stick.top || notice.top >= stick.bottom, "notice $notice covers the Stick button $stick")
        mainClock.advanceTimeBy(2000)
        onAllNodesWithTag(NOTICE_TAG).assertCountEquals(0)
    }

    @Test
    fun aCancelledPenTouchLeavesNoStroke() = runComposeUiTest {
        val rig = host()
        swipe(rig, cancelled = true)
        assertEquals(0, rig.draft.strokeCount())
        assertNull(rig.draft.line)
        assertTrue(!rig.draft.canUndo)
    }

    @Test
    fun aReleasedPenTouchStillDrawsAStroke() = runComposeUiTest {
        val rig = host()
        swipe(rig, cancelled = false)
        assertEquals(1, rig.draft.strokeCount())
        assertTrue(rig.draft.canUndo)
    }

    @Test
    fun aCancelledTextTapOpensNoTypingFieldAndKeepsTheEarlierText() = runComposeUiTest {
        val rig = host()
        rig.draft.pickTool(StickerTool.TEXT)
        val earlier = TextDraft(GridPoint(100, 100), "earlier")
        rig.draft.typing = earlier
        frame()
        rig.pilfered = true
        onNodeWithTag(CANVAS).performTouchInput {
            down(center)
            up()
        }
        rig.pilfered = false
        repeat(3) { frame() }
        assertSame(earlier, rig.draft.typing)
        assertTrue(rig.draft.empty)
    }

    @Test
    fun aReleasedTextTapCommitsTheEarlierTextAndOpensAField() = runComposeUiTest {
        val rig = host()
        rig.draft.pickTool(StickerTool.TEXT)
        rig.draft.typing = TextDraft(GridPoint(100, 100), "earlier")
        frame()
        onNodeWithTag(CANVAS).performTouchInput {
            down(center)
            up()
        }
        repeat(3) { frame() }
        assertEquals(1, rig.draft.items.size)
        assertEquals("", rig.draft.typing?.text)
    }

    @Test
    fun aCancelledEraserTouchBringsTheErasedMarksBack() = runComposeUiTest {
        val rig = host()
        rig.draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))
        val before = rig.draft.items.toList()
        rig.draft.pickTool(StickerTool.ERASER)
        frame()
        swipe(rig, cancelled = true)
        assertEquals(before, rig.draft.items.toList())
        assertEquals(1, rig.draft.strokeCount())
    }

    @Test
    fun aReleasedEraserTouchStillErases() = runComposeUiTest {
        val rig = host()
        rig.draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))
        rig.draft.pickTool(StickerTool.ERASER)
        frame()
        swipe(rig, cancelled = false)
        assertEquals(0, rig.draft.strokeCount())
    }

    @Test
    fun twitchyCancelledAndReleasedPenTouchesDrawExactlyTheReleasedOnes() {
        val touches = twitchyTouches(CHAOS_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches)) {
            val rig = host()
            val seed = twitchySeed(CHAOS_SEED)
            val random = Random(seed)
            var released = 0
            repeat(touches) { touch ->
                if (rig.draft.full) rig.draft.undo()
                val before = rig.draft.strokeCount()
                val cancelled = random.nextInt(2) == 0
                rig.pilfered = cancelled
                twitch(onNodeWithTag(CANVAS), random, CHAOS_REACH)
                rig.pilfered = false
                repeat(random.nextInt(0, CHAOS_WAIT_FRAMES)) { frame() }
                val after = rig.draft.strokeCount()
                val what = "touch $touch of seed $seed, cancelled=$cancelled, strokes $before -> $after"
                if (cancelled) {
                    assertEquals(before, after, what)
                } else if (!rig.draft.full) {
                    assertEquals(before + 1, after, what)
                    released++
                }
                assertNull(rig.draft.line, what)
            }
            assertTrue(released > touches / 4, "only $released touches were released")
        }
    }

    private companion object {
        const val CANVAS = "sticker-canvas"
        const val CHAOS_SEED = 20261121
        const val CHAOS_TOUCHES = 120
        const val CHAOS_REACH = 150f
        const val CHAOS_WAIT_FRAMES = 6
    }
}
