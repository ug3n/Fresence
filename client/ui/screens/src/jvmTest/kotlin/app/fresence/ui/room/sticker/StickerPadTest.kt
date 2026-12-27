package app.fresence.ui.room.sticker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.sticker.StickerPapers
import app.fresence.card.sticker.stickerRim
import app.fresence.card.sticker.stickerShape
import app.fresence.card.sticker.tonedPaper
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.model.GridPoint
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.unthrottledClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.CountingResources
import app.fresence.ui.room.ReadLog
import app.fresence.ui.room.WARMUP_WAIT_MS
import app.fresence.ui.room.clip.after
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.slot
import app.fresence.ui.room.coldResources
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.Season
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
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
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.Font
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val PINK = "Pink paper"
private const val GREEN = "Green paper"
private const val WIDTH = 360
private const val HEIGHT = 760
private const val TEAR_PX = 48f
private const val CORNER_PX = 4
private const val SCRIM_FRAMES = 240

@OptIn(ExperimentalTestApi::class)
class StickerPadTest {
    private fun runBare(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

    private val felt = mutableListOf<Haptic>()
    private val engine = object : HapticEngine {
        override val deviceClass = HapticClass.RICH

        override fun play(haptic: Haptic): Boolean {
            felt += haptic
            return true
        }

        override fun stop() = Unit
    }

    private fun ticks() = felt.count { it == Haptic.STICKER_PEEL_TICK }

    private fun ComposeUiTest.pad(
        onClose: () -> Unit = {},
        back: TestBack? = null,
        settleFor: Long = 1500,
        height: Int = HEIGHT,
        under: @Composable BoxScope.() -> Unit = {},
        onDraft: (StickerDraft) -> Unit = {},
        reads: ReadLog = ReadLog(),
        stage: StickerStage = StickerStage.PAD,
        dark: Boolean = false,
        season: Season? = null,
        desktop: Boolean = false,
    ): StickerDraft {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = stage).also(onDraft)
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher, back) {
                if (back != null) dispatcher?.addInput(back)
                onDispose { if (back != null) dispatcher?.removeInput(back) }
            }
            TileTime(Instant.fromEpochSeconds(1_800_000_120), *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme(), motionScheme = MotionScheme.expressive()) {
                    val haptics = Haptics(engine, LocalHapticFeedback.current, unthrottledClock())
                    val symbols = Font(Res.font.material_symbols_rounded).let { font -> remember(font) { FontFamily(font) } }
                    CompositionLocalProvider(LocalHaptics provides haptics, LocalSymbolFamily provides symbols, LocalSeason provides season) {
                        WithRunner {
                            CountingResources(reads) {
                                Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(WIDTH.dp, height.dp)) {
                                    under()
                                    StickerDraftLayers(draft, onStick = { _, _ -> true }, onClose = onClose, warmup = reads::warmup, desktop = desktop)
                                }
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(settleFor)
        return draft
    }

    private fun ComposeUiTest.center(name: String) = onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot.center

    private fun ComposeUiTest.pull(name: String, up: Float, release: Boolean = true) {
        val from = center(name)
        onRoot().performTouchInput {
            down(from)
            repeat(8) { i -> moveTo(from + Offset(0f, -up * (i + 1) / 8f)) }
            if (release) up()
        }
    }

    private fun ComposeUiTest.settle() = mainClock.advanceTimeBy(4000)

    @Test
    fun aNoticeOverTheStickerPadSitsAboveTheTray() = runBare {
        lateinit var runner: Runner
        mainClock.autoAdvance = false
        pad(under = {
            runner = LocalRunner.current
            NoticeHost(runner.notices)
        })
        mainClock.advanceTimeBy(500)
        runner.tell("Could not send the sticker", NoticeKind.ERROR)
        mainClock.advanceTimeBy(500)
        val notice = onNodeWithTag(NOTICE_TAG).fetchSemanticsNode().boundsInRoot
        val tray = onNodeWithTag("sticker-pad-tray").fetchSemanticsNode().boundsInRoot
        assertTrue(notice.bottom <= tray.top, "notice $notice covers the tray $tray")
    }

    @Test
    fun theTrayHoldsOnePadPerPaper() = runBare {
        pad()
        listOf("Yellow paper", PINK, "Blue paper", GREEN).forEach {
            onNodeWithContentDescription(it).assertIsDisplayed().assertHasClickAction()
        }
    }

    private val shapeNames = listOf("Snowflake shape", "Star shape", "Bauble shape")
    private val paperNames = listOf("Yellow paper", PINK, "Blue paper", GREEN)

    private fun ComposeUiTest.boundsOf(name: String) = onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot

    @Test
    fun outsideTheSeasonThePadHasOneRowAndNoShapes() = runBare {
        pad()
        shapeNames.forEach { onNodeWithContentDescription(it).assertDoesNotExist() }
        val tray = onNodeWithTag("sticker-pad-tray").fetchSemanticsNode().boundsInRoot
        assertEquals(padTrayHeight(emptyList()).value * density.density, tray.height, 1f)
    }

    @Test
    fun inTheSeasonThePadShowsTheSeasonShapesAsASecondRowOfSheets() = runBare {
        pad(season = Season.NEW_YEAR)
        shapeNames.forEach { onNodeWithContentDescription(it).assertIsDisplayed().assertHasClickAction() }
        paperNames.forEach { onNodeWithContentDescription(it).assertIsDisplayed() }
        val tray = onNodeWithTag("sticker-pad-tray").fetchSemanticsNode().boundsInRoot
        val firstRow = paperNames.map { boundsOf(it) }
        val secondRow = shapeNames.map { boundsOf(it) }
        secondRow.forEach { assertTrue(it.top >= firstRow.maxOf { r -> r.bottom }, "a shape sheet $it overlaps the papers") }
        secondRow.forEach { assertTrue(it.bottom <= tray.bottom && it.left >= tray.left && it.right <= tray.right, "a shape sheet $it leaves the tray $tray") }
        assertEquals(1, secondRow.map { it.top.toInt() }.distinct().size)
        (firstRow + secondRow).forEach { assertEquals(firstRow.first().width, it.width, 1f) }
    }

    @Test
    fun theTrayGrowsToHoldBothRowsAndKeepsItsBottomEdge() = runBare {
        pad(season = Season.NEW_YEAR)
        val tray = onNodeWithTag("sticker-pad-tray").fetchSemanticsNode().boundsInRoot
        assertEquals(padTrayHeight(Season.NEW_YEAR.shapes).value * density.density, tray.height, 1f)
        assertTrue(tray.height > padTrayHeight(emptyList()).value * density.density)
        assertEquals(HEIGHT * density.density, tray.bottom, 1f)
    }

    @Test
    fun tearingAShapeSheetStartsAStickerOfThatShape() = runBare {
        val draft = pad(season = Season.NEW_YEAR)
        pull("Star shape", TEAR_PX + 30f)
        settle()
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertEquals(StickerShape.STICKER_SHAPE_STAR, draft.shape)
        assertEquals(StickerShape.STICKER_SHAPE_STAR, draft.sticker().shape)
        assertEquals(StickerShape.STICKER_SHAPE_STAR, draft.art().shape)
    }

    @Test
    fun everyShapeSheetTearsToItsOwnShape() = runBare {
        val draft = pad(season = Season.NEW_YEAR)
        shapeNames.zip(Season.NEW_YEAR.shapes).forEach { (name, shape) ->
            tap(name)
            settle()
            assertEquals(shape, draft.shape, name)
            onRoot().performTouchInput {
                down(Offset(WIDTH / 2f, 20f))
                up()
            }
            settle()
            assertEquals(StickerStage.PAD, draft.handoff.stage)
        }
    }

    @Test
    fun aPaperSheetTornAfterAShapeSheetIsAPlainPaper() = runBare {
        val draft = pad(season = Season.NEW_YEAR)
        tap("Bauble shape")
        settle()
        onRoot().performTouchInput {
            down(Offset(WIDTH / 2f, 20f))
            up()
        }
        settle()
        tap(GREEN)
        settle()
        assertEquals(Paper.PAPER_GREEN, draft.paper)
        assertEquals(StickerShape.STICKER_SHAPE_UNSPECIFIED, draft.sticker().shape)
    }

    @Test
    fun theFourPaperSheetsKeepTheirOwnSilhouetteInTheSeason() = runBare {
        val draft = pad(season = Season.NEW_YEAR)
        pull(PINK, TEAR_PX + 30f)
        settle()
        assertEquals(Paper.PAPER_PINK, draft.paper)
        assertEquals(StickerShape.STICKER_SHAPE_UNSPECIFIED, draft.sticker().shape)
    }

    @Test
    fun aShortPullOnAShapeSheetSticksItBackAndStartsNothing() = runBare {
        val draft = pad(season = Season.NEW_YEAR)
        pull("Snowflake shape", TEAR_PX * 0.7f)
        settle()
        assertEquals(StickerStage.PAD, draft.handoff.stage)
        assertEquals(StickerShape.STICKER_SHAPE_UNSPECIFIED, draft.shape)
        assertEquals(PadPhase.PADS, assertNotNull(draft.handoff.pad).phase)
    }

    @Test
    fun closingTheEditorOfAShapeSheetFliesItBackIntoItsOwnSlot() = runBare {
        val draft = pad(season = Season.NEW_YEAR)
        val pad = assertNotNull(draft.handoff.pad)
        val index = pad.sheets.indexOfFirst { it.shape == StickerShape.STICKER_SHAPE_BAUBLE }
        tap("Bauble shape")
        settle()
        mainClock.autoAdvance = false
        onRoot().performTouchInput {
            down(Offset(WIDTH / 2f, 20f))
            up()
        }
        val home = pad.pad(index).center
        var nearest = Float.MAX_VALUE
        repeat(90) {
            mainClock.advanceTimeBy(16)
            if (draft.handoff.shelving) nearest = minOf(nearest, (pad.sheetRect().center - home).getDistance())
        }
        mainClock.autoAdvance = true
        settle()
        assertTrue(nearest < 2f, "the shape sheet did not land in its own slot, nearest ${nearest}px")
        assertEquals(PadPhase.PADS, pad.phase)
        assertEquals(StickerStage.PAD, draft.handoff.stage)
    }

    @Test
    fun theEditorPanelRisesFromTheTwoRowTrayTopInTheSeason() = runBare {
        mainClock.autoAdvance = false
        pad(season = Season.NEW_YEAR)
        val trayTop = HEIGHT - padTrayHeight(Season.NEW_YEAR.shapes).value
        tap("Star shape")
        val tops = (1..60).map {
            mainClock.advanceTimeBy(16)
            onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue(tops.first() <= trayTop + 1f && tops.first() >= trayTop - 40f, "the panel did not start at the tray top ($trayTop): $tops")
        assertTrue(tops.zipWithNext().all { (a, b) -> b <= a + 0.5f }, "the panel top edge moved down: $tops")
    }

    @Test
    fun theSheetFollowsTheFingerWithAdhesiveResistanceUntilItTears() {
        assertEquals(0.5f, padHold(0f))
        assertEquals(1f, padHold(1f))
        assertEquals(0.5f * 40f, padPeel(40f))
        assertEquals(TEAR_PX, padTearDistance(76f, 1f))
        assertEquals(120f, padTearDistance(200f, 1f), 0.001f)
        assertTrue(padTilt(0) != padTilt(1))
        (0 until 4).forEach { assertTrue(padTilt(it) in -2f..2f) }
    }

    private fun ComposeUiTest.sheet(i: Int) = onNodeWithTag(padSheetTag(i)).fetchSemanticsNode().boundsInRoot.center

    @Test
    fun everyPaperFoldsOnlyAStripHalfThePeelDeepAtAnyPullAngle() {
        val side = 200
        val diagonal = side * sqrt(2f)
        StickerPapers.forEach { paper ->
            val rim = stickerRim(paper)
            val shape = stickerShape(paper)
            (180..360 step 15).forEach { degrees ->
                val angle = degrees * PI.toFloat() / 180f
                val pull = Offset(cos(angle), sin(angle))
                listOf(1f, 4f, 16f, 48f).forEach { peel ->
                    val image = ImageBitmap(side, side)
                    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(side.toFloat(), side.toFloat())) {
                        drawPadFold(rim, padCorner(paper), pull, peel, Color.Red, shape) { drawRect(Color.White) }
                    }
                    val pixels = image.toPixelMap()
                    val flap = (0 until side).sumOf { x -> (0 until side).count { y -> pixels[x, y].let { it.red > 0.5f && it.green < 0.3f } } }
                    val bound = (peel / 2f + 1f) * diagonal
                    assertTrue(flap <= bound, "$paper pulled at $degrees deg with $peel px of peel folds $flap px, over ${bound.toInt()}")
                }
            }
        }
    }

    @Test
    fun aFoldPulledAtAnAngleShrinksAwayInsteadOfVanishingInOneFrame() = runComposeUiTest {
        var flap = Color.Unspecified
        val draft = pad(under = { flap = lerp(tonedPaper(StickerPapers.last()), MaterialTheme.colorScheme.scrim, 0.14f) })
        val pad = assertNotNull(draft.handoff.pad)
        mainClock.autoAdvance = false
        val from = center(GREEN)
        onRoot().performTouchInput {
            down(from)
            moveTo(from + Offset(-50f, -TEAR_PX * 4f))
        }
        val shown = mutableListOf<Int>()
        repeat(40) {
            mainClock.advanceTimeByFrame()
            if (pad.torn) shown += pixelsOf(flap)
        }
        onRoot().performTouchInput { up() }
        val flat = shown.indexOfFirst { it <= shown.max() / 50 }
        assertTrue(flat > 0, "the fold never flattened, flap pixels per frame: $shown")
        assertTrue(shown[flat - 1] <= shown.max() / 10, "the fold vanished from ${shown[flat - 1]} pixels in one frame, flap pixels per frame: $shown")
    }

    @Test
    fun aSheetReleasedRightAfterTheTearUncurlsWithoutASnap() = runBare {
        val draft = pad()
        val pad = assertNotNull(draft.handoff.pad)
        mainClock.autoAdvance = false
        val from = center(GREEN)
        onRoot().performTouchInput {
            down(from)
            repeat(4) { moveTo(from + Offset(0f, -TEAR_PX * 2f * (it + 1) / 4f)) }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
        onRoot().performTouchInput { up() }
        val folds = mutableListOf<Float>()
        repeat(60) {
            mainClock.advanceTimeByFrame()
            if (draft.handoff.torn) folds += pad.curl.coerceAtLeast(0f) * pad.sheetRect().width / pad.pad(pad.active).width
        }
        val unfolding = folds.takeWhile { it > folds.first() * 0.05f }.size
        assertTrue(unfolding >= 12, "the fold flattened in $unfolding frames, visible fold per frame: ${folds.map { "%.1f".format(it) }}")
    }

    @Test
    fun theSheetMovesHalfThePullUntilItFreesThenFollowsTheFinger() = runBare {
        pad()
        val rest = sheet(1)
        pull(PINK, TEAR_PX * 0.8f, release = false)
        mainClock.advanceTimeBy(100)
        assertEquals(rest.y - TEAR_PX * 0.4f, sheet(1).y, 1f)
        onRoot().performTouchInput { up() }
        settle()
        assertEquals(rest.y, sheet(1).y, 0.5f)
        pull(PINK, TEAR_PX + 30f, release = false)
        mainClock.advanceTimeBy(1000)
        assertEquals(rest.y - TEAR_PX - 30f, sheet(1).y, 1f)
    }

    @Test
    fun theFoldGrabsTheLowerLeftTipOnTheSilhouetteItself() {
        StickerPapers.forEach { paper ->
            val corner = padCorner(paper)
            assertTrue(corner in stickerRim(paper), "$paper")
            assertTrue(corner.x < 0.5f && corner.y > 0.5f, "$paper $corner")
        }
    }

    @Test
    fun releasingBeforeTheThresholdReSticksThePad() = runBare {
        val draft = pad()
        pull(PINK, TEAR_PX * 0.7f)
        settle()
        assertEquals(StickerStage.PAD, draft.handoff.stage)
        assertEquals(Paper.PAPER_YELLOW, draft.paper)
        assertEquals(0, ticks())
        onNodeWithContentDescription(PINK).assertIsDisplayed()
    }

    @Test
    fun aReStuckPadCanBeTornAgain() = runBare {
        val draft = pad()
        pull(PINK, TEAR_PX * 0.7f)
        settle()
        pull(PINK, TEAR_PX + 30f)
        settle()
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertEquals(Paper.PAPER_PINK, draft.paper)
    }

    @Test
    fun releasingPastTheThresholdTearsOneSheetIntoTheEditor() = runBare {
        val draft = pad()
        pull(PINK, TEAR_PX + 30f)
        assertEquals(1, ticks())
        settle()
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertEquals(Paper.PAPER_PINK, draft.paper)
        assertEquals(false, draft.handoff.torn)
        assertEquals(1, ticks())
        onNodeWithText("Stick").assertIsDisplayed()
        onNodeWithContentDescription(PINK).assertDoesNotExist()
    }

    private fun ComposeUiTest.scrimOverFrames(frames: Int): List<Float> = List(frames) {
        mainClock.advanceTimeByFrame()
        onRoot().captureToImage().toPixelMap()[CORNER_PX, CORNER_PX].alpha
    }

    @Test
    fun theScrimDoesNotJumpWhenTheTornSheetLandsInTheEditor() = runComposeUiTest {
        mainClock.autoAdvance = false
        val draft = pad()
        pull(PINK, TEAR_PX + 30f)
        val alphas = scrimOverFrames(SCRIM_FRAMES)
        assertEquals(false, draft.handoff.torn)
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        val steps = alphas.zipWithNext { a, b -> abs(b - a) }
        assertTrue(alphas.all { it > 0.4f }, "the scrim drops out while the sheet is torn or lands: $alphas")
        assertTrue(steps.max() < 0.1f, "the scrim jumps in one frame: $alphas")
    }

    @Test
    fun aDesktopPadAndEditorDrawNoScrimAtAnyFrame() = runComposeUiTest {
        mainClock.autoAdvance = false
        val draft = pad(desktop = true)
        val open = scrimOverFrames(SCRIM_FRAMES)
        pull(PINK, TEAR_PX + 30f)
        val torn = scrimOverFrames(SCRIM_FRAMES)
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertTrue((open + torn).all { it == 0f }, "a desktop scrim is drawn: ${open + torn}")
    }

    @Test
    fun aPhoneScrimFadesInWithTheTray() = runComposeUiTest {
        mainClock.autoAdvance = false
        pad(settleFor = 0)
        val open = scrimOverFrames(SCRIM_FRAMES)
        assertTrue(open.first() < 0.3f && open.last() > 0.4f, "the scrim does not fade in with the tray: $open")
    }

    @Test
    fun aTearTicksOnceWhenCrossedAndStaysTornWhenTheFingerReturnsUnderTheThreshold() = runBare {
        val draft = pad()
        val from = center(PINK)
        val reach = TEAR_PX + 30f
        onRoot().performTouchInput {
            down(from)
            repeat(8) { i -> moveTo(from + Offset(0f, -reach * (i + 1) / 8f)) }
        }
        assertEquals(1, ticks())
        onRoot().performTouchInput {
            repeat(8) { i -> moveTo(from + Offset(0f, -reach * (7 - i) / 8f)) }
            up()
        }
        settle()
        assertEquals(1, ticks())
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertEquals(Paper.PAPER_PINK, draft.paper)
    }

    @Test
    fun theRestOfThePadStaysBehindWhenASheetIsTorn() = runComposeUiTest {
        pad()
        val at = center(PINK)
        val pixel = { onRoot().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()] }
        val before = pixel()
        pull(PINK, TEAR_PX + 60f, release = false)
        mainClock.advanceTimeBy(1000)
        val after = pixel()
        val gap = abs(before.red - after.red) + abs(before.green - after.green) + abs(before.blue - after.blue)
        assertTrue(gap < 0.2f, "the pad is gone under the torn sheet: $before then $after")
    }

    @Test
    fun theTornSheetLandsOnThePaperSlotOfTheEditor() = runBare {
        val draft = pad()
        pull(GREEN, TEAR_PX + 30f)
        settle()
        val slot = assertNotNull(draft.handoff.slot)
        val paper = onNodeWithTag("sticker-paper").fetchSemanticsNode().boundsInRoot
        assertEquals(slot.left, paper.left, 1f)
        assertEquals(slot.top, paper.top, 1f)
        assertEquals(slot.width, paper.width, 1f)
    }

    @Test
    fun aSheetTornAfterTheEditorClosedWithMarkupFliesBlank() = runComposeUiTest {
        val draft = pad()
        drawAndCloseToTheTray(draft)
        mainClock.autoAdvance = false
        tap(GREEN)
        var frames = 0
        while (!draft.handoff.torn && frames++ < 50) mainClock.advanceTimeByFrame()
        repeat(6) { mainClock.advanceTimeByFrame() }
        assertTrue(draft.handoff.torn, "the sheet landed before the check")
        val flying = checkNotNull(draft.handoff.pad).sheetRect().center
        val pixel = onRoot().captureToImage().toPixelMap()[flying.x.toInt(), flying.y.toInt()]
        assertTrue(pixel.red > 0.5f, "the torn sheet flies with the closed draft's markup: $pixel")
    }

    @Test
    fun aTapOnAPadTearsItAndOpensTheEditor() = runBare {
        val draft = pad()
        val at = center(GREEN)
        onRoot().performTouchInput {
            down(at)
            up()
        }
        settle()
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertEquals(Paper.PAPER_GREEN, draft.paper)
    }

    @Test
    fun theEditorHasNoPaperRow() = runBare {
        pad()
        pull(PINK, TEAR_PX + 30f)
        settle()
        listOf("Yellow paper", PINK, "Blue paper", GREEN).forEach { onNodeWithContentDescription(it).assertDoesNotExist() }
    }

    @Test
    fun backClosesTheTrayOnce() = runBare {
        var closed = 0
        val back = TestBack()
        val draft = pad(onClose = { closed++ }, back = back)
        runOnIdle { back.back() }
        settle()
        assertEquals(1, closed)
        assertEquals(StickerStage.PAD, draft.handoff.stage)
    }

    @Test
    fun aTapOnTheDimmedRoomClosesTheTray() = runBare {
        var closed = 0
        pad(onClose = { closed++ })
        onRoot().performTouchInput {
            down(Offset(30f, 60f))
            up()
        }
        settle()
        assertEquals(1, closed)
    }

    @Test
    fun aSwipeDownOnTheTrayClosesIt() = runBare {
        var closed = 0
        pad(onClose = { closed++ })
        onRoot().performTouchInput { swipe(Offset(180f, HEIGHT - 30f), Offset(180f, HEIGHT.toFloat()), 200) }
        settle()
        assertEquals(0, closed)
        onRoot().performTouchInput { swipe(Offset(180f, HEIGHT - 130f), Offset(180f, HEIGHT - 10f), 200) }
        settle()
        assertEquals(1, closed)
    }

    @Test
    fun aTapOnTheTrayBesideThePadsKeepsItOpen() = runBare {
        var closed = 0
        val draft = pad(onClose = { closed++ })
        onRoot().performTouchInput {
            down(Offset(180f, HEIGHT - 10f))
            up()
        }
        settle()
        assertEquals(0, closed)
        assertEquals(StickerStage.PAD, draft.handoff.stage)
    }

    private fun ComposeUiTest.pixels(match: (Color) -> Boolean): Int {
        val image = onRoot().captureToImage().toPixelMap()
        return (0 until image.width).sumOf { x -> (0 until image.height).count { y -> match(image[x, y]) } }
    }

    private fun ComposeUiTest.pixelsOf(color: Color): Int = pixels { abs(it.red - color.red) + abs(it.green - color.green) + abs(it.blue - color.blue) < 0.03f }

    private fun ComposeUiTest.magentaPixels(): Int = pixels { it.red - it.green > 0.3f && it.blue - it.green > 0.3f && abs(it.red - it.blue) < 0.1f }

    @Test
    fun aPadIsNotSeenOnTheRisingTrayBeforeItPops() = runComposeUiTest {
        var pink = Color.Unspecified
        mainClock.autoAdvance = false
        pad(settleFor = 0, under = { pink = tonedPaper(Paper.PAPER_PINK) })
        val beforePop = (1..9).map {
            mainClock.advanceTimeBy(16)
            pixelsOf(pink)
        }
        assertTrue(beforePop.all { it == 0 }, "the pink pad shows on the tray before its pop, pink pixels per frame: $beforePop")
        mainClock.advanceTimeBy(1500)
        assertTrue(pixelsOf(pink) > 1000, "the pink pad never showed")
    }

    @Test
    fun whatTheTrayCoversStaysCoveredUntilTheEditorSheetIsUp() = runComposeUiTest {
        pad(under = { Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 104.dp).size(140.dp, 30.dp).background(Color.Magenta)) })
        assertEquals(0, magentaPixels(), "the stand-in is not under the tray")
        mainClock.autoAdvance = false
        val at = center(PINK)
        onRoot().performTouchInput {
            down(at)
            up()
        }
        val shown = (1..90).map {
            mainClock.advanceTimeBy(16)
            magentaPixels()
        }
        assertTrue(shown.all { it == 0 }, "what the tray covered showed during the tear, stand-in pixels per frame: $shown")
    }

    @Test
    fun thePadsPopOneAfterAnotherInTheirOrder() = runBare {
        lateinit var stage: StickerPad
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            val density = LocalDensity.current
            val haptics = Haptics(engine, LocalHapticFeedback.current, unthrottledClock())
            stage = remember {
                StickerPad(StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD), scope, density, MotionScheme.expressive(), haptics)
            }
            LaunchedEffect(stage) { stage.open() }
        }
        val started = IntArray(StickerPapers.size) { -1 }
        repeat(60) { frame ->
            mainClock.advanceTimeBy(16)
            started.indices.forEach { if (started[it] < 0 && stage.popScale(it) > POP_STARTED) started[it] = frame }
        }
        assertTrue(started.all { it >= 0 }, "a pad never popped: ${started.toList()}")
        assertTrue(started.toList().zipWithNext().all { (a, b) -> b > a }, "the pads did not pop in order: ${started.toList()}")
        assertTrue(started.first() * 16 >= 100, "the first pad popped before the tray was up: ${started.toList()}")
    }

    private class Chroma(val tray: Color, paper: Color) {
        private fun of(c: Color) = floatArrayOf(c.red, c.green, c.blue).let { v -> v.map { it - v.average().toFloat() } }
        private val shift = of(paper).zip(of(tray)) { a, b -> a - b }
        private val norm = shift.sumOf { (it * it).toDouble() }.toFloat()

        fun reached(c: Color) = of(c).zip(of(tray)) { a, b -> a - b }.zip(shift) { d, s -> d * s }.sum() / norm > 0.15f
    }

    private fun ComposeUiTest.share(image: ImageBitmap, rect: Rect, chroma: Chroma): Float {
        val pixels = image.toPixelMap()
        val xs = rect.left.toInt().coerceAtLeast(0) until rect.right.toInt().coerceAtMost(pixels.width)
        val ys = rect.top.toInt().coerceAtLeast(0) until rect.bottom.toInt().coerceAtMost(pixels.height)
        if (xs.isEmpty() || ys.isEmpty()) return 0f
        return xs.sumOf { x -> ys.count { y -> chroma.reached(pixels[x, y]) } } / (xs.count() * ys.count()).toFloat()
    }

    @Test
    fun aPadStackComesInWithItsSheetNotAfterIt() {
        var chroma: Chroma? = null
        var paper = Color.Unspecified
        runComposeUiTest {
            pad(under = { paper = tonedPaper(Paper.PAPER_GREEN) })
            val at = onNodeWithContentDescription(GREEN).fetchSemanticsNode().boundsInRoot
            chroma = Chroma(onRoot().captureToImage().toPixelMap()[(at.right + 9f).toInt(), (at.top + 30f).toInt()], paper)
        }
        runComposeUiTest {
            mainClock.autoAdvance = false
            pad(settleFor = 0)
            val rows = (1..60).map {
                mainClock.advanceTimeBy(16)
                val sheet = onNodeWithTag(padSheetTag(3)).fetchSemanticsNode().boundsInRoot
                val image = onRoot().captureToImage()
                val core = share(image, Rect(sheet.left + 14f, sheet.top + 14f, sheet.right - 14f, sheet.bottom - 14f), chroma!!)
                val strip = share(image, Rect(sheet.right + 1.5f, sheet.top + 12f, sheet.right + 4f, sheet.bottom - 12f), chroma!!)
                core to strip
            }
            val half = rows.indexOfFirst { it.first > 0.5f }
            assertTrue(half >= 0, "the pad never showed: $rows")
            assertTrue(rows[half].second > 0.5f, "the stack of the pad was cut off while its sheet was in, sheet and stack share per frame: $rows")
        }
    }

    private fun ComposeUiTest.tap(name: String) {
        val at = center(name)
        onRoot().performTouchInput {
            down(at)
            up()
        }
    }

    @Test
    fun theTornSheetHandsOverToTheEditorPaperWithoutAJump() = runBare {
        pad()
        mainClock.autoAdvance = false
        tap(PINK)
        val tops = mutableListOf<Float>()
        var handedOverAt: Float? = null
        repeat(90) {
            mainClock.advanceTimeBy(16)
            val sheet = onAllNodesWithTag(padSheetTag(1)).fetchSemanticsNodes().firstOrNull()
            val paper = onAllNodesWithTag("sticker-paper").fetchSemanticsNodes().firstOrNull()
            if (sheet == null && paper != null && handedOverAt == null) handedOverAt = paper.boundsInRoot.top
            (sheet ?: paper)?.let { tops += it.boundsInRoot.top }
        }
        assertTrue(tops.size > 60, "the sheet or the paper was missing in some frames: $tops")
        val steps = tops.zipWithNext { a, b -> b - a }
        val tail = steps.drop(steps.indices.minBy { steps[it] })
        assertTrue(tail.zipWithNext().all { (a, b) -> abs(b) <= abs(a) + 1 }, "the paper jumped or snapped, top per frame: $tops")
        assertEquals(tops.last(), assertNotNull(handedOverAt), 1f, "the paper did not take over in place at rest")
    }

    @Test
    fun theShadowDoesNotJumpWhenTheEditorPaperTakesOver() = runComposeUiTest {
        val draft = pad(dark = true)
        mainClock.autoAdvance = false
        tap(PINK)
        var flying: ImageBitmap? = null
        var frames = 0
        while (frames++ < 120) {
            mainClock.advanceTimeByFrame()
            if (!draft.handoff.torn && flying != null) break
            if (draft.handoff.torn) flying = onRoot().captureToImage()
        }
        val before = assertNotNull(flying, "the sheet never flew").toPixelMap()
        repeat(3) { mainClock.advanceTimeByFrame() }
        val after = onRoot().captureToImage().toPixelMap()
        val slot = assertNotNull(draft.handoff.slot).inflate(8f)
        val changed = (slot.top.toInt()..slot.bottom.toInt()).sumOf { y ->
            (slot.left.toInt()..slot.right.toInt()).count { x ->
                val a = before[x, y]
                val b = after[x, y]
                abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.1f
            }
        }
        assertTrue(changed < 10, "pixels of the paper changed when the editor paper took over: $changed")
    }

    @Test
    fun theCurlOfAPulledSheetIsFlatBeforeTheEditorPaperTakesOver() = runBare {
        val draft = pad()
        val pad = assertNotNull(draft.handoff.pad)
        mainClock.autoAdvance = false
        pull(PINK, TEAR_PX * 4)
        var lastSheetCurl: Float? = null
        repeat(120) {
            if (draft.handoff.torn) lastSheetCurl = pad.curl
            mainClock.advanceTimeBy(16)
        }
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertFalse(draft.handoff.torn, "the editor paper never took over")
        assertEquals(0f, assertNotNull(lastSheetCurl, "the sheet never flew"), 0.01f, "the sheet handed over still curled")
    }

    @Test
    fun theTornSheetNeverMovesDownOnItsWayToTheEditorPaper() = runBare {
        pad()
        mainClock.autoAdvance = false
        tap(PINK)
        val tops = mutableListOf<Float>()
        repeat(120) {
            onAllNodesWithTag(padSheetTag(1)).fetchSemanticsNodes().firstOrNull()?.let { tops += it.boundsInRoot.top }
            mainClock.advanceTimeBy(16)
        }
        assertTrue(tops.size > 20, "the torn sheet was not seen in flight: $tops")
        assertTrue(tops.first() - tops.last() > HEIGHT / 3f, "the torn sheet did not go up to its rest spot: $tops")
        assertTrue(tops.zipWithNext().all { (a, b) -> b <= a + 1f }, "the torn sheet moved down, top per frame: $tops")
    }

    @Test
    fun theEditorPaperIsItsSilhouetteNotASquare() = runComposeUiTest {
        var pink = Color.Unspecified
        val draft = pad(under = { pink = tonedPaper(Paper.PAPER_PINK) })
        tap(PINK)
        settle()
        val slot = assertNotNull(draft.handoff.slot)
        val image = onRoot().captureToImage().toPixelMap()
        fun paper(dx: Int, dy: Int) = image[slot.left.toInt() + dx, slot.top.toInt() + dy]
            .let { abs(it.red - pink.red) + abs(it.green - pink.green) + abs(it.blue - pink.blue) < 0.03f }
        assertTrue(!paper(1, 1), "the paper corner is square")
        assertTrue(paper((slot.width * 0.5f).toInt(), (slot.height * 0.3f).toInt()), "the paper is missing inside its silhouette")
    }

    @Test
    fun theEditorSheetWrapsItsContentOnATallWindow() = runBare {
        val tall = 1400
        pad(height = tall)
        tap(PINK)
        settle()
        val handle = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot
        assertTrue(tall - handle.top < tall / 2f, "the sheet is ${tall - handle.top} px tall on a $tall px window, its content needs far less")
        onNodeWithText("Stick").assertExists()
    }

    @Test
    fun oneBottomPanelAndOneHandleAreDrawnFromTearToRest() = runComposeUiTest {
        var handle = Color.Unspecified
        mainClock.autoAdvance = false
        pad(under = { handle = MaterialTheme.colorScheme.outlineVariant })
        tap(GREEN)
        fun isHandle(c: Color) = abs(c.red - handle.red) + abs(c.green - handle.green) + abs(c.blue - handle.blue) < 0.02f
        val bars = (1..45).map {
            mainClock.advanceTimeBy(16)
            val map = onRoot().captureToImage().toPixelMap()
            var count = 0
            var inBar = false
            for (y in 0 until map.height) {
                val hit = (166..194).all { isHandle(map[it, y]) }
                if (hit && !inBar) count++
                inBar = hit
            }
            count to onAllNodesWithTag("sticker-handle").fetchSemanticsNodes().size
        }
        assertTrue(bars.all { it.first <= 1 && it.second == 1 }, "expected one handle node and at most one handle bar in every frame from tear to rest: $bars")
        assertEquals(1 to 1, bars.last(), "the handle is missing at rest")
    }

    @Test
    fun thePanelTopEdgeOnlyMovesUpFromTheTrayHeightToTheSheetHeight() = runBare {
        mainClock.autoAdvance = false
        pad()
        val trayTop = HEIGHT - 144f
        tap(PINK)
        val tops = (1..60).map {
            mainClock.advanceTimeBy(16)
            onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue(tops.first() <= trayTop + 1f, "the panel started below the tray height ($trayTop): $tops")
        assertTrue(tops.zipWithNext().all { (a, b) -> b <= a + 0.5f }, "the panel top edge moved down: $tops")
        assertTrue(tops.last() < HEIGHT / 2f, "the panel did not reach the sheet height: $tops")
    }

    @Test
    fun theOtherPadsAlphaOnlyFallsDuringTheOpen() = runBare {
        val draft = pad()
        val pad = assertNotNull(draft.handoff.pad)
        mainClock.autoAdvance = false
        val others = listOf(0, 2, 3)
        val alphas = others.associateWith { mutableListOf(pad.popAlpha(it)) }
        tap(PINK)
        repeat(60) {
            mainClock.advanceTimeBy(16)
            others.forEach { alphas.getValue(it) += pad.popAlpha(it) }
        }
        others.forEach { i ->
            val trace = alphas.getValue(i)
            assertEquals(1f, trace.first(), 0.01f)
            assertTrue(trace.zipWithNext().all { (a, b) -> b <= a }, "pad $i alpha rose during the open: $trace")
            assertEquals(0f, trace.last(), 0.01f, "pad $i alpha did not fade out during the open: $trace")
        }
    }

    @Test
    fun onCloseThePanelReturnsToTheTrayHeightAndThePadsComeBack() = runBare {
        val back = TestBack()
        val draft = pad(back = back)
        val trayTop = HEIGHT - 144f
        tap(PINK)
        settle()
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        val editorTop = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.top
        assertTrue(editorTop < trayTop - 200f, "the panel did not grow to the sheet height: $editorTop")
        onNodeWithContentDescription(PINK).assertDoesNotExist()
        runOnIdle { back.back() }
        settle()
        assertEquals(StickerStage.PAD, draft.handoff.stage)
        val closedTop = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.top
        assertEquals(trayTop, closedTop, 1f, "the panel did not return to the tray height: $closedTop")
        listOf("Yellow paper", PINK, "Blue paper", GREEN).forEach {
            onNodeWithContentDescription(it).assertIsDisplayed().assertHasClickAction()
        }
    }

    @Test
    fun aPadReturnedFromTheEditorRestsUntorn() = runBare {
        val back = TestBack()
        val draft = pad(back = back)
        tap(PINK)
        settle()
        runOnIdle { back.back() }
        settle()
        val pad = checkNotNull(draft.handoff.pad)
        assertEquals(PadPhase.PADS, pad.phase)
        assertEquals(-1, pad.active)
        assertTrue(!pad.torn, "the pad came back from the editor still torn")
    }

    @Test
    fun onceTheTrayIsUpTheTearReadsNoResourceForTheEditor() = runBare {
        coldResources()
        val reads = ReadLog()
        val warmed = reads.warmups.get()
        val draft = pad(reads = reads)
        waitUntil(timeoutMillis = WARMUP_WAIT_MS) { reads.warmups.get() > warmed }
        reads.clear()
        tap(PINK)
        mainClock.advanceTimeBy(4000)
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        onNodeWithText("Stick").assertIsDisplayed()
        assertEquals(emptyList(), reads.toList(), "the editor read resources in its first frames")
    }

    private fun ComposeUiTest.readsOfTheEditorMount(warm: Boolean): List<String> {
        coldResources()
        if (warm) runBlocking { warmStickerEditorStrings() }
        val reads = ReadLog()
        pad(reads = reads, stage = StickerStage.EDITOR, settleFor = 200)
        onNodeWithText("Stick").assertIsDisplayed()
        return reads.toList()
    }

    @Test
    fun aColdStickerEditorReadsItsStringsWhileItMounts() = runBare {
        assertTrue(readsOfTheEditorMount(warm = false).isNotEmpty())
    }

    @Test
    fun onceWarmedTheStickerEditorReadsNoStringWhileItMounts() = runBare {
        assertEquals(emptyList(), readsOfTheEditorMount(warm = true))
    }

    @Test
    fun aPullDownReleasedWithVelocityKeepsMovingDownOnTheNextFrame() = runBare {
        val draft = pad()
        tap(PINK)
        settle()
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        mainClock.autoAdvance = false
        val grab = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.center
        val step = 25f
        onRoot().performTouchInput {
            down(grab)
            repeat(8) { moveBy(Offset(0f, step), 16) }
        }
        val held = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.top
        onRoot().performTouchInput { up() }
        val tops = mutableListOf(held)
        repeat(6) {
            mainClock.advanceTimeBy(16)
            tops += onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.top
        }
        val moved = tops.zipWithNext { a, b -> b - a }
        assertTrue(moved.take(3).all { it >= step * 0.5f }, "the sheet stalled or slowed after the release, top per frame: $tops")
    }

    @Test
    fun aPullDownToThePadsNeverLeavesTheShrinkingPanelEmpty() = runBare {
        val draft = pad()
        val pad = assertNotNull(draft.handoff.pad)
        tap(PINK)
        settle()
        mainClock.autoAdvance = false
        val grab = onNodeWithTag("sticker-handle").fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput {
            down(grab)
            repeat(8) { moveBy(Offset(0f, 40f), 16) }
            up()
        }
        val shown = mutableListOf<Pair<Float, Float>>()
        repeat(60) {
            mainClock.advanceTimeBy(16)
            shown += editorShown(draft.handoff.rise.value) to listOf(0, 2, 3).maxOf { pad.popAlpha(it) }
        }
        assertEquals(StickerStage.PAD, draft.handoff.stage)
        val empty = shown.filter { (editor, pads) -> editor + pads < 0.99f }
        assertTrue(empty.isEmpty(), "editor and pads alpha per frame, both faded: $empty of $shown")
    }

    private fun ComposeUiTest.drawAndCloseToTheTray(draft: StickerDraft) {
        tap(PINK)
        settle()
        runOnIdle { draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500))) }
        onRoot().performTouchInput {
            down(Offset(WIDTH / 2f, 20f))
            up()
        }
        settle()
        assertEquals(StickerStage.PAD, draft.handoff.stage)
    }

    @Test
    fun closingTheEditorToTheTrayFliesThePaperBackIntoItsPad() = runBare {
        val draft = pad()
        val pad = assertNotNull(draft.handoff.pad)
        tap(PINK)
        settle()
        runOnIdle { draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500))) }
        mainClock.autoAdvance = false
        onRoot().performTouchInput {
            down(Offset(WIDTH / 2f, 20f))
            up()
        }
        val home = pad.pad(1).center
        val gaps = mutableListOf<Float>()
        val both = mutableListOf<Int>()
        repeat(90) { f ->
            mainClock.advanceTimeBy(16)
            val sheet = onAllNodesWithTag(padSheetTag(1)).fetchSemanticsNodes().isNotEmpty()
            val paper = onAllNodesWithTag("sticker-paper").fetchSemanticsNodes().isNotEmpty()
            if (draft.handoff.shelving) {
                if (paper || !sheet) both += f
                gaps += (pad.sheetRect().center - home).getDistance()
            }
        }
        assertTrue(gaps.size > 5, "the paper did not fly back: $gaps")
        assertTrue(gaps.zipWithNext().all { (a, b) -> b <= a + 0.5f }, "the paper moved away from its pad: $gaps")
        assertTrue(both.isEmpty(), "frames with the editor paper and the flying sheet out of step: $both")
        assertEquals(StickerStage.PAD, draft.handoff.stage)
        assertEquals(PadPhase.PADS, pad.phase)
        assertEquals(-1, pad.active)
    }

    @Test
    fun theSheetClosedToTheTrayLandsAsThePadTopWithoutItsMarkup() = runComposeUiTest {
        val draft = pad()
        val pad = assertNotNull(draft.handoff.pad)
        tap(PINK)
        settle()
        runOnIdle {
            for (y in 300..700 step 100) draft.addStroke(listOf(GridPoint(150, y), GridPoint(850, y)))
        }
        mainClock.autoAdvance = false
        onRoot().performTouchInput {
            down(Offset(WIDTH / 2f, 20f))
            up()
        }
        var landing: ImageBitmap? = null
        repeat(90) {
            mainClock.advanceTimeBy(16)
            if (draft.handoff.shelving && pad.flight.value < 0.05f) landing = onRoot().captureToImage()
        }
        mainClock.autoAdvance = true
        settle()
        val home = pad.pad(1).translate(pad.origin)
        val before = assertNotNull(landing, "the sheet never reached its pad").toPixelMap()
        val after = onRoot().captureToImage().toPixelMap()
        var off = 0
        var all = 0
        for (x in home.left.toInt() until home.right.toInt()) {
            for (y in home.top.toInt() until home.bottom.toInt()) {
                all++
                val a = before[x, y]
                val b = after[x, y]
                if (maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) > 0.1f) off++
            }
        }
        assertTrue(off < all / 200, "the landing sheet differs from the resting pad in $off of $all pixels")
    }

    @Test
    fun aPadTappedAfterTheEditorClosedToTheTrayStartsABlankSticker() = runBare {
        val draft = pad()
        drawAndCloseToTheTray(draft)
        tap(GREEN)
        settle()
        assertEquals(StickerStage.EDITOR, draft.handoff.stage)
        assertEquals(Paper.PAPER_GREEN, draft.paper)
        assertTrue(draft.empty && !draft.canUndo, "the closed draft's markup came along on a new pad")
    }

    @Test
    fun restoreDraftInTheNewStickerBringsTheClosedMarkupBack() = runBare {
        val draft = pad()
        tap(PINK)
        settle()
        onNodeWithTag("sticker-restore").assertDoesNotExist()
        onRoot().performTouchInput {
            down(Offset(WIDTH / 2f, 20f))
            up()
        }
        settle()
        tap(PINK)
        settle()
        onNodeWithTag("sticker-restore").assertDoesNotExist()
        runOnIdle { draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500))) }
        onRoot().performTouchInput {
            down(Offset(WIDTH / 2f, 20f))
            up()
        }
        settle()
        tap(GREEN)
        settle()
        onNodeWithTag("sticker-restore").assertIsDisplayed().performClick()
        settle()
        assertEquals(Paper.PAPER_GREEN, draft.paper)
        assertEquals(1, draft.items.size)
        onNodeWithTag("sticker-restore").assertDoesNotExist()
        runOnIdle { draft.undo() }
        assertTrue(draft.empty, "the restore is not one undo step")
    }

    private fun ComposeUiTest.typingInTheEditor(): StickerDraft {
        val draft = pad(stage = StickerStage.EDITOR, desktop = true)
        onNodeWithText("Text").performClick()
        settle()
        onNodeWithTag("sticker-canvas").performMouseInput { click() }
        settle()
        return draft
    }

    @Test
    fun textTypedAfterPickingAnInkLandsOnTheNote() = runBare {
        val draft = typingInTheEditor()
        onNodeWithContentDescription("Red ink").performMouseInput { click() }
        settle()
        onNode(isFocused()).performTextInput("word")
        runOnIdle { draft.commitText() }
        assertEquals("word", draft.items.single().text?.text)
    }

    @Test
    fun textTypedAfterAnUndoLandsOnTheNote() = runBare {
        val draft = typingInTheEditor()
        onNode(isFocused()).performTextInput("one")
        onNodeWithTag("sticker-canvas").performMouseInput { click(center / 2f) }
        settle()
        onNodeWithContentDescription("Undo").performMouseInput { click() }
        settle()
        onNode(isFocused()).performTextInput("two")
        runOnIdle { draft.commitText() }
        assertEquals("two", draft.items.single().text?.text)
    }

    @Test
    fun theEditorPaperCastsAShadowInsteadOfADarkRing() = runComposeUiTest {
        var paper = Color.Unspecified
        val draft = pad(dark = false, under = { paper = tonedPaper(Paper.PAPER_GREEN) })
        tap(GREEN)
        settle()
        val slot = assertNotNull(draft.handoff.slot)
        val image = onRoot().captureToImage().toPixelMap()
        val x = slot.center.x.toInt()
        val bottom = slot.bottom.toInt()
        val dp = with(density) { 1.dp.toPx() }
        val sheet = image[x, bottom + (14 * dp).toInt()].luminance()
        val contact = image[x, bottom + (0.5f * dp).toInt().coerceAtLeast(1)].luminance()
        assertTrue(contact < sheet * 0.9f, "no dark contact edge under the paper: $contact, sheet $sheet")
        val halo = (3 * dp).toInt()
        val beyond = (halo..(12 * dp).toInt()).map { image[x, bottom + it].luminance() }
        assertTrue(beyond.all { abs(it - sheet) < 0.02f }, "the shadow reaches wider than 3 dp or a rim shows: $beyond, sheet $sheet")
        val edge = image[x, bottom - 2].luminance()
        assertEquals(paper.luminance(), edge, 0.02f, "the paper's own edge is not paper colour")
    }
}

private const val POP_STARTED = 0.86f
