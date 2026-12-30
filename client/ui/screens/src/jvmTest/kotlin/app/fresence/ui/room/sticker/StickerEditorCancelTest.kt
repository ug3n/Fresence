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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.WordsSizes
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.model.GridPoint
import app.fresence.model.STICKER_GRID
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
import app.fresence.uikit.captureToImage
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import org.jetbrains.compose.resources.Font
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StickerEditorCancelTest {
    private class Rig {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        var pilfered = false
        lateinit var runner: Runner
        var open by mutableStateOf(true)
        var closed = 0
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
                                if (rig.open) StickerDraftLayers(rig.draft, onStick = { _, _ -> true }, onClose = { rig.closed++ })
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
    fun theStickerEditorRetryNoticeSitsAboveThePaperAndRetries() = runComposeUiTest {
        val rig = host(withNotices = true)
        var retried = 0
        rig.runner.offer("Could not send the sticker", "Retry", NoticeKind.ERROR) { retried++ }
        mainClock.advanceTimeBy(1000)
        val notice = onNodeWithTag(NOTICE_TAG).fetchSemanticsNode().boundsInRoot
        val canvas = onNodeWithTag(CANVAS).fetchSemanticsNode().boundsInRoot
        assertTrue(notice.bottom <= canvas.top, "notice $notice covers the canvas $canvas")
        onNodeWithText("Retry").performClick()
        mainClock.advanceTimeBy(1000)
        assertEquals(1, retried)
        onAllNodesWithTag(NOTICE_TAG).assertCountEquals(0)
    }

    @Test
    fun aNoticeShowingWhenTheStickerEditorOpensMovesAboveThePaper() = runComposeUiTest {
        val rig = host(withNotices = true, open = false)
        rig.runner.tell("Copied")
        mainClock.advanceTimeBy(500)
        rig.open = true
        mainClock.advanceTimeBy(1000)
        val notices = onAllNodesWithTag(NOTICE_TAG).fetchSemanticsNodes()
        assertEquals(1, notices.size)
        val notice = notices.single().boundsInRoot
        val canvas = onNodeWithTag(CANVAS).fetchSemanticsNode().boundsInRoot
        val stick = onNodeWithText("Stick").fetchSemanticsNode().boundsInRoot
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

    private fun ComposeUiTest.drag(points: List<Offset>) {
        onNodeWithTag(CANVAS).performTouchInput {
            down(Offset(width * points.first().x, height * points.first().y))
            points.drop(1).forEach { moveTo(Offset(width * it.x, height * it.y)) }
        }
    }

    private fun ComposeUiTest.release(rig: Rig, cancelled: Boolean = false) {
        rig.pilfered = cancelled
        onNodeWithTag(CANVAS).performTouchInput { up() }
        rig.pilfered = false
        repeat(3) { frame() }
    }

    private fun ComposeUiTest.holdRoughCircle(rig: Rig) {
        val random = Random(CHAOS_SEED)
        drag(
            List(CIRCLE_MOVES + 1) {
                val turn = 2 * PI * it / CIRCLE_MOVES
                val radius = 0.25 * (1 + CIRCLE_JITTER * (2 * random.nextDouble() - 1))
                Offset((0.5 + radius * cos(turn)).toFloat(), (0.5 + radius * sin(turn)).toFloat())
            },
        )
        mainClock.advanceTimeBy(HOLD_WAIT)
        waitForIdle()
        assertRound(checkNotNull(rig.draft.line))
    }

    private fun assertRound(points: List<GridPoint>) {
        val x = (points.minOf { it.x } + points.maxOf { it.x }) / 2.0
        val y = (points.minOf { it.y } + points.maxOf { it.y }) / 2.0
        val radii = points.map { hypot(it.x - x, it.y - y) }
        val spread = (radii.max() - radii.min()) / radii.average()
        assertTrue(spread < ROUND_SPREAD, "not a circle, radius spread $spread over ${points.size} points")
    }

    private fun StickerDraft.onlyStroke(): List<GridPoint> = checkNotNull(unpackStrokes(checkNotNull(items.single().strokes))).single().points

    @Test
    fun aJitteryPenLineComesOutSmootherAndEndsAtTheReleasePoint() = runComposeUiTest {
        val rig = host()
        drag(List(LINE_MOVES + 1) { Offset(0.2f + 0.6f * it / LINE_MOVES, if (it % 2 == 0) 0.5f - LINE_JITTER else 0.5f + LINE_JITTER) })
        var side = 0f
        onNodeWithTag(CANVAS).performTouchInput { side = width.toFloat() }
        release(rig)
        val drawn = rig.draft.onlyStroke()
        val middle = Offset(side * 0.5f, side * 0.5f).toGrid(side).y
        val amplitude = Offset(side * 0.5f, side * (0.5f + LINE_JITTER)).toGrid(side).y - middle
        val worst = drawn.drop(drawn.size / 4).dropLast(drawn.size / 4).maxOf { abs(it.y - middle) }
        assertTrue(worst < amplitude * 0.7, "jitter $amplitude came out as $worst")
        val end = Offset(side * 0.8f, side * (0.5f - LINE_JITTER)).toGrid(side)
        assertTrue(hypot((drawn.last().x - end.x).toDouble(), (drawn.last().y - end.y).toDouble()) <= 2.0, "ends at ${drawn.last()}, released at $end")
    }

    private fun ComposeUiTest.canvasPixels(): PixelMap = onNodeWithTag(CANVAS).captureToImage().toPixelMap()

    private fun inked(now: PixelMap, blank: PixelMap): List<Offset> = (0 until now.height).flatMap { y ->
        (0 until now.width).filter { x -> blank[x, y].luminance() - now[x, y].luminance() > INK_CONTRAST }.map { x -> Offset(x.toFloat(), y.toFloat()) }
    }

    private fun farthest(from: List<Offset>, to: List<Offset>): Float = from.maxOf { a -> to.minOf { b -> (a - b).getDistance() } }

    @Test
    fun theInkStaysWhereItWasDrawnWhenTheFingerLifts() = runComposeUiTest {
        val rig = host()
        val blank = canvasPixels()
        drag(List(LINE_MOVES + 1) { Offset(0.25f + 0.5f * it / LINE_MOVES, 0.4f + 0.1f * sin(2 * PI * it / LINE_MOVES).toFloat()) })
        frame()
        val drawn = inked(canvasPixels(), blank)
        release(rig)
        assertEquals(1, rig.draft.strokeCount())
        val kept = inked(canvasPixels(), blank)
        assertTrue(drawn.size > LINE_MOVES && kept.size > LINE_MOVES, "ink pixels: ${drawn.size} drawn, ${kept.size} kept")
        val moved = maxOf(farthest(drawn, kept), farthest(kept, drawn))
        assertTrue(moved <= INK_SHIFT, "the ink moved by $moved px when the finger lifted")
    }

    @Test
    fun aHeldRoughCircleIsStoredAsACircle() = runComposeUiTest {
        val rig = host()
        holdRoughCircle(rig)
        onNodeWithTag(CANVAS).performTouchInput { moveBy(Offset(3f, 2f)) }
        release(rig)
        assertRound(rig.draft.onlyStroke())
    }

    @Test
    fun aHeldShapeThatIsCancelledStoresNothing() = runComposeUiTest {
        val rig = host()
        holdRoughCircle(rig)
        release(rig, cancelled = true)
        assertEquals(0, rig.draft.strokeCount())
        assertNull(rig.draft.line)
        assertTrue(!rig.draft.canUndo)
    }

    @Test
    fun oneUndoRemovesTheSnappedShape() = runComposeUiTest {
        val rig = host()
        holdRoughCircle(rig)
        release(rig)
        assertRound(rig.draft.onlyStroke())
        rig.draft.undo()
        assertEquals(0, rig.draft.strokeCount())
        assertTrue(!rig.draft.canUndo)
    }

    private fun ComposeUiTest.tapWith(fingers: Int, from: Offset = Offset(0.3f, 0.5f), heldMs: Long = 60) {
        onNodeWithTag(CANVAS).performTouchInput {
            repeat(fingers) { down(it, Offset(width * (from.x + 0.18f * it), height * from.y)) }
            advanceEventTime(heldMs)
            repeat(fingers) { up(it) }
        }
        repeat(3) { frame() }
    }

    private fun Rig.withStrokes(count: Int) = also { repeat(count) { draft.addStroke(listOf(GridPoint(100, 200 + 100 * it), GridPoint(900, 200 + 100 * it))) } }

    @Test
    fun twoFingersUndoAndThreeFingersRedo() = runComposeUiTest {
        val rig = host().withStrokes(2)
        tapWith(2)
        assertEquals(1, rig.draft.strokeCount())
        tapWith(2)
        assertEquals(0, rig.draft.strokeCount())
        tapWith(2)
        assertEquals(0, rig.draft.strokeCount())
        tapWith(3)
        assertEquals(1, rig.draft.strokeCount())
        tapWith(4)
        assertEquals(1, rig.draft.strokeCount())
        tapWith(3)
        assertEquals(2, rig.draft.strokeCount())
        assertTrue(!rig.draft.canRedo)
    }

    @Test
    fun aTwoFingerTapHalfOffThePaperUndoesAndKeepsTheEditorOpen() = runComposeUiTest {
        val rig = host().withStrokes(2)
        for ((step, fingers) in listOf(listOf(OnPaper, OffPaper), listOf(OffPaper, OnPaper)).withIndex()) {
            onNodeWithTag("sticker-area").performTouchInput {
                fingers.forEachIndexed { id, at -> down(id, Offset(width * at.x, height * at.y)) }
                advanceEventTime(60)
                fingers.indices.forEach { up(it) }
            }
            mainClock.advanceTimeBy(1000)
            assertEquals(1 - step, rig.draft.strokeCount(), "fingers at $fingers")
            assertEquals(0, rig.closed, "fingers at $fingers")
        }
    }

    @Test
    fun twoFingersWithTheEraserUndoAndKeepWhatCanBeRedone() = runComposeUiTest {
        val rig = host().withStrokes(3)
        rig.draft.undo()
        rig.draft.pickTool(StickerTool.ERASER)
        frame()
        tapWith(2, Offset(0.5f, 0.35f))
        assertEquals(1, rig.draft.strokeCount())
        tapWith(3, Offset(0.3f, 0.35f))
        tapWith(3, Offset(0.3f, 0.35f))
        assertEquals(3, rig.draft.strokeCount())
    }

    @Test
    fun aSecondFingerCancelsAStrokeThatHasJustBegun() = runComposeUiTest {
        val rig = host().withStrokes(1)
        onNodeWithTag(CANVAS).performTouchInput {
            down(0, Offset(width * 0.3f, height * 0.5f))
            moveTo(0, Offset(width * 0.5f, height * 0.5f))
        }
        frame()
        assertTrue(rig.draft.line != null)
        onNodeWithTag(CANVAS).performTouchInput { down(1, Offset(width * 0.6f, height * 0.6f)) }
        frame()
        assertNull(rig.draft.line)
        onNodeWithTag(CANVAS).performTouchInput {
            moveTo(0, Offset(width * 0.7f, height * 0.5f))
            up(0)
            up(1)
        }
        frame()
        assertEquals(1, rig.draft.strokeCount())
        assertNull(rig.draft.line)
    }

    @Test
    fun aPalmThatLandsLateLeavesTheStroke() = runComposeUiTest {
        val rig = host()
        onNodeWithTag(CANVAS).performTouchInput {
            down(0, Offset(width * 0.2f, height * 0.5f))
            repeat(30) { moveTo(0, Offset(width * (0.2f + 0.01f * it), height * 0.5f)) }
            down(1, Offset(width * 0.7f, height * 0.8f))
            repeat(10) { moveTo(0, Offset(width * (0.5f + 0.01f * it), height * 0.5f)) }
            up(1)
            up(0)
        }
        repeat(3) { frame() }
        assertEquals(1, rig.draft.strokeCount())
    }

    @Test
    fun noDotShowsOnThePaperWhileTheWidthSliderMoves() = runComposeUiTest {
        val rig = host()
        rig.draft.addStroke(listOf(GridPoint(100, 100), GridPoint(200, 100)))
        mainClock.advanceTimeBy(1000)
        onNode(hasContentDescription("Line width") and hasClickAction()).performClick()
        mainClock.advanceTimeBy(1000)
        val blank = canvasPixels()
        val slider = onNodeWithTag(WIDTH_TAG)
        slider.performTouchInput { down(Offset(width / 2f, height * 0.5f)) }
        slider.performTouchInput { moveTo(Offset(width / 2f, height * 0.05f)) }
        mainClock.advanceTimeBy(500)
        val canvas = onNodeWithTag(CANVAS).fetchSemanticsNode().boundsInRoot.topLeft
        val popup = slider.fetchSemanticsNode().boundsInRoot.inflate(SLIDER_AIR)
        assertEquals(0, inked(canvasPixels(), blank).count { !popup.contains(canvas + it) })
        slider.performTouchInput { up() }
    }

    @Test
    fun twitchyFingerTapsAndStrokesStepTheHistoryExactly() {
        val touches = twitchyTouches(TAP_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches)) {
            val rig = host()
            val seed = twitchySeed(CHAOS_SEED)
            val random = Random(seed)
            var strokes = 0
            var redoable = 0
            repeat(touches) { touch ->
                val fingers = random.nextInt(1, 5)
                val held = random.nextLong(10, 200)
                val at = Offset(0.1f + 0.3f * random.nextFloat(), 0.2f + 0.6f * random.nextFloat())
                tapWith(fingers, at, held)
                when {
                    fingers == 1 -> {
                        strokes++
                        redoable = 0
                    }
                    fingers == 2 && strokes > 0 -> {
                        strokes--
                        redoable++
                    }
                    fingers == 3 && redoable > 0 -> {
                        strokes++
                        redoable--
                    }
                }
                val what = "touch $touch of seed $seed: $fingers fingers for $held ms at $at"
                assertEquals(strokes, rig.draft.strokeCount(), what)
                assertEquals(redoable > 0, rig.draft.canRedo, what)
                assertNull(rig.draft.line, what)
            }
        }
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
                val twitched = twitch(onNodeWithTag(CANVAS), random, CHAOS_REACH)
                rig.pilfered = false
                repeat(random.nextInt(0, CHAOS_WAIT_FRAMES)) { frame() }
                val after = rig.draft.strokeCount()
                val what = "touch $touch of seed $seed, cancelled=$cancelled, strokes $before -> $after"
                if (cancelled) {
                    assertEquals(before, after, what)
                } else if (twitched.doubled) {
                    assertTrue(after in before - 1..before + 1, what)
                } else if (!rig.draft.full) {
                    assertEquals(before + 1, after, what)
                    released++
                }
                assertNull(rig.draft.line, what)
            }
            assertTrue(released > touches / 4, "only $released touches were released")
        }
    }

    private fun ComposeUiTest.spotOf(draft: StickerDraft, knob: Boolean): Rect? {
        val frame = draft.words.frame ?: return null
        val side = onNodeWithTag(CANVAS).fetchSemanticsNode().size.width.toFloat()
        val touch = PaperTouch(Rect(Offset.Zero, Size(side, side)), density)
        return Rect(touch.px(if (knob && draft.words.picked) touch.knobAt(frame) else frame.center), GRAB_SPREAD)
    }

    private fun assertOnPaper(place: WordsPlace, what: String) {
        val far = (place.centre - Offset(STICKER_GRID / 2f, STICKER_GRID / 2f)).getDistance()
        assertTrue(far <= STICKER_GRID * 0.4f + 1f, "$what: the text is $far off the middle")
        assertTrue(place.size in WordsSizes.first.toFloat()..WordsSizes.last.toFloat(), "$what: size ${place.size}")
        assertTrue(abs(place.tilt) <= 180f, "$what: tilt ${place.tilt}")
    }

    @Test
    fun twitchyCarriesOfTheTextStayOnThePaperAndTakeOneUndoStep() {
        val touches = twitchyTouches(CARRY_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches)) {
            val rig = host()
            val draft = rig.draft
            val words = draft.words
            val seed = twitchySeed(CHAOS_SEED)
            val random = Random(seed)
            var carried = 0
            var turned = 0
            var cancelled = 0
            draft.pickTool(StickerTool.TEXT)
            repeat(touches) { touch ->
                if (words.typed.isBlank()) draft.write(WORDS)
                repeat(random.nextInt(1, CHAOS_WAIT_FRAMES)) { frame() }
                val typed = words.typed
                val before = words.place
                val couldUndo = draft.canUndo
                val origin = if (random.nextInt(4) == 0) null else spotOf(draft, knob = random.nextBoolean())
                val played = twitch(onNodeWithTag(CANVAS), random, CHAOS_REACH, origin, cancels = true) {
                    words.place?.let { assertOnPaper(it, "touch $touch of seed $seed, finger down") }
                }
                repeat(2) { frame() }
                val after = words.place
                val what = "touch $touch of seed $seed, $before -> $after: ${played.text}"
                assertEquals(0, rig.closed, what)
                assertEquals(0, draft.items.size, what)
                if (played.cancelled) {
                    cancelled++
                    assertEquals(typed, words.typed, what)
                    assertEquals(before, after, what)
                    assertEquals(couldUndo, draft.canUndo, what)
                } else if (after != before || words.typed != typed) {
                    if (words.typed == typed) carried++
                    if (after != null && after.tilt != (before?.tilt ?: 0f)) turned++
                    val left = words.typed
                    draft.undo()
                    assertEquals(typed to before, words.typed to words.place, "undo after $what")
                    draft.redo()
                    assertEquals(left to after, words.typed to words.place, "redo after $what")
                } else {
                    assertEquals(couldUndo, draft.canUndo, what)
                }
            }
            assertTrue(carried > touches / 4 && turned > touches / 20 && cancelled > 0, "carried $carried, turned $turned, cancelled $cancelled of $touches")
        }
    }

    private companion object {
        const val WORDS = "coffee?"
        const val GRAB_SPREAD = 10f
        const val CARRY_TOUCHES = 120
        val OnPaper = Offset(0.5f, 0.5f)
        val OffPaper = Offset(0.5f, 0.02f)
        const val CANVAS = "sticker-canvas"
        const val SLIDER_AIR = 24f
        const val CHAOS_SEED = 20261121
        const val CHAOS_TOUCHES = 120
        const val CHAOS_REACH = 150f
        const val TAP_TOUCHES = 80
        const val CHAOS_WAIT_FRAMES = 6
        const val LINE_MOVES = 40
        const val LINE_JITTER = 0.015f
        const val INK_CONTRAST = 0.3f
        const val INK_SHIFT = 6f
        const val CIRCLE_MOVES = 48
        const val CIRCLE_JITTER = 0.06
        const val ROUND_SPREAD = 0.03
        const val HOLD_WAIT = 700L
    }
}
