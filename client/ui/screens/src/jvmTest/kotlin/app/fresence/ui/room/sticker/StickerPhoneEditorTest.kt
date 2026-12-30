package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.model.GridPoint
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.ui.app.SlidingKeyboard
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.WithRunner
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.room.CountingResources
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.ReadLog
import app.fresence.ui.room.coldResources
import app.fresence.ui.room.holdMenu
import app.fresence.ui.room.shakesWhenFull
import app.fresence.ui.season.LocalSeason
import app.fresence.ui.season.Season
import app.fresence.ui.warmStrings
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalKeyboardInsets
import app.fresence.uikit.captureToImage
import app.fresence.uikit.channelDistance
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.traceFrames
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerShape
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

private const val SWITCH_FRAMES = 30
private const val PAPER_TOLERANCE = 6f / 255

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
class StickerPhoneEditorTest {
    private var draft by mutableStateOf<StickerDraft?>(null)
    private val input = TestBack()
    private var refusals = 0
    private val menu = HoldMenu()
    private var season by mutableStateOf<Season?>(null)

    private fun ComposeUiTest.card(stickers: Int) {
        val friend = HoldTarget.Friend(Sample.theo, "Theo", stickers)
        menu.stickerEntry(onFull = { refusals++ }) { draft = StickerDraft(Sample.friends, it.account, it.name) }
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(input)
                    onDispose { dispatcher.removeInput(input) }
                }
                WithRunner {
                    Box(Modifier.size(360.dp, 760.dp)) {
                        val held = Modifier.holdMenu(menu, Haptics(null, LocalHapticFeedback.current), friend)
                        Box(Modifier.offset(20.dp, 40.dp).shakesWhenFull(menu, friend).testTag("card").size(320.dp, 200.dp).then(held))
                        draft?.let { open ->
                            CompositionLocalProvider(LocalSeason provides season) {
                                StickerDraftLayers(open, onStick = { _, _ -> true }, onClose = { draft = null })
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.hold() {
        mainClock.autoAdvance = false
        onNodeWithTag("card").performTouchInput { down(center) }
        mainClock.advanceTimeBy(1000)
        waitForIdle()
    }

    @Test
    fun aNewStickerKeepsTheKeyboardAwayUntilItIsAskedFor() = runComposeUiTest {
        card(stickers = 0)
        hold()
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        assertEquals(false, menu.open)
        onNodeWithTag(PHONE_FIELD_TAG).assertIsNotFocused()
        askForKeyboard()
        onNodeWithTag(PHONE_FIELD_TAG).assertIsFocused()
        onNodeWithTag(PHONE_FIELD_TAG).performTextInput("hi")
        assertEquals("hi", draft?.words?.typed)
    }

    @Test
    fun doneOnTheKeyboardLeavesTheTextAndATapOnThePaperTypesAgain() = runComposeUiTest {
        card(stickers = 0)
        hold()
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        askForKeyboard()
        onNodeWithTag(PHONE_FIELD_TAG).performTextInput("hi")
        onAllNodesWithTag(CARET_TAG).assertCountEquals(1)
        onNodeWithTag(PHONE_FIELD_TAG).performImeAction()
        mainClock.advanceTimeBy(500)
        onNodeWithTag(PHONE_FIELD_TAG).assertIsNotFocused()
        onAllNodesWithTag(CARET_TAG).assertCountEquals(0)
        assertEquals("hi", draft?.words?.typed)
        onNodeWithTag("sticker-canvas").performTouchInput { click(Offset(center.x, height * 0.85f)) }
        mainClock.advanceTimeBy(500)
        onNodeWithTag(PHONE_FIELD_TAG).assertIsFocused()
        onAllNodesWithTag(CARET_TAG).assertCountEquals(1)
    }

    @Test
    fun onlyAFreshStickerIsDealtAPaper() {
        val kinds = paperKinds(listOf(StickerShape.STICKER_SHAPE_STAR))
        fun StickerDraft.dealt(seed: Int) = dealPaper(kinds, Random(seed)).let { it.paper to it.shape }
        fun fresh() = StickerDraft(Sample.friends, Sample.theo, "Theo")
        assertEquals(kinds.map { it.paper to it.shape }.toSet(), List(64) { fresh().dealt(it) }.toSet())

        val blue = Sticker(paper = Paper.PAPER_BLUE)
        val kept = fresh().also {
            it.paper = Paper.PAPER_BLUE
            it.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))
            it.keep()
        }.kept
        val held = listOf(
            StickerDraft(Sample.friends, Sample.theo, "Theo", continued = Continued("Ann", blue, Rect.Zero, 0f)),
            StickerDraft(Sample.friends, Sample.theo, "Theo", kept = assertNotNull(kept)),
            StickerDraft(Sample.friends, Sample.theo, "Theo", inPlace = true),
        )
        held.forEach { draft ->
            val before = draft.paper to draft.shape
            repeat(64) { assertEquals(before, draft.dealt(it)) }
        }
    }

    @Test
    fun aHoldOnAFullCardShakesItAndOpensNothing() = runComposeUiTest {
        card(stickers = STICKERS_PER_ROOM)
        val rest = onNodeWithTag("card").fetchSemanticsNode().positionInRoot.x
        mainClock.autoAdvance = false
        onNodeWithTag("card").performTouchInput { down(center) }
        val seen = List(70) {
            mainClock.advanceTimeByFrame()
            waitForIdle()
            onNodeWithTag("card").fetchSemanticsNode().positionInRoot.x
        }
        assertEquals(1, refusals)
        assertNull(draft)
        onAllNodesWithTag(PHONE_FIELD_TAG).assertCountEquals(0)
        assertNotEquals(rest, seen.minBy { it })
        assertEquals(rest, seen.last())
    }

    @Test
    fun backWhileAFingerCarriesTheTextPutsItBackAndKeepsTheDraft() = runComposeUiTest {
        card(stickers = 0)
        hold()
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        val open = assertNotNull(draft)
        askForKeyboard()
        open.write("coffee")
        mainClock.advanceTimeBy(100)
        onNodeWithTag("sticker-canvas").performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(12f, 12f)) }
        }
        mainClock.advanceTimeByFrame()
        assertNotNull(open.words.place)
        runOnUiThread { input.back() }
        mainClock.advanceTimeBy(2000)
        waitForIdle()
        assertNull(draft)
        val kept = assertNotNull(open.kept)
        assertEquals("coffee", kept.typed)
        assertNull(kept.place)
    }

    private fun ComposeUiTest.readsOfTheMount(warm: Boolean): List<String> {
        coldResources()
        if (warm) runBlocking { warmStrings() }
        val reads = ReadLog()
        mainClock.autoAdvance = false
        setContent {
            CountingResources(reads) {
                MaterialTheme(motionScheme = MotionScheme.expressive()) {
                    WithRunner {
                        Box(Modifier.size(360.dp, 760.dp)) {
                            StickerDraftLayers(StickerDraft(Sample.friends, Sample.theo, "Theo"), onStick = { _, _ -> true }, onClose = {})
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(200)
        waitForIdle()
        onNodeWithText("Stick").assertExists()
        return reads.toList()
    }

    @Test
    fun aColdEditorReadsItsStringsWhileItMounts() = runComposeUiTest { assertTrue(readsOfTheMount(warm = false).isNotEmpty()) }

    @Test
    fun onceWarmedTheEditorReadsNoStringWhileItMounts() = runComposeUiTest { assertEquals(emptyList(), readsOfTheMount(warm = true)) }

    private val lens = AskLens()
    private var stuck: Sticker? = null

    private fun ComposeUiTest.editor(camera: StillCamera? = lens, keyboard: SlidingKeyboard? = null, width: Dp = 360.dp) {
        mainClock.autoAdvance = false
        draft = StickerDraft(Sample.friends, Sample.theo, "Theo", shots = AskFiles()).also { it.camera = camera }
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(input)
                    onDispose { dispatcher.removeInput(input) }
                }
                CompositionLocalProvider(LocalKeyboardInsets provides keyboard?.insets) {
                    WithRunner {
                        Box(Modifier.size(width, 760.dp)) {
                            draft?.let { open ->
                                StickerDraftLayers(open, onStick = { _, sticker -> true.also { stuck = sticker } }, onClose = { draft = null })
                            }
                        }
                    }
                }
            }
        }
        settle()
    }

    private fun ComposeUiTest.settle() = repeat(3) {
        mainClock.advanceTimeBy(700)
        waitForIdle()
    }

    private fun ComposeUiTest.press(text: String) {
        onNodeWithText(text).performClick()
        settle()
    }

    private fun ComposeUiTest.pressIcon(label: String) {
        onNodeWithContentDescription(label).performClick()
        settle()
    }

    private fun ComposeUiTest.toExchange() {
        onNodeWithTag(EXCHANGE_MODE_TAG).performClick()
        settle()
    }

    private fun ComposeUiTest.ask(question: String) {
        toExchange()
        press(question)
    }

    @Test
    fun aReadyQuestionAndAPhotoAreStuckTogether() = runComposeUiTest {
        editor()
        ask("what are you up to?")
        onNodeWithText("Stick").assertDoesNotExist()
        press("Take photo")
        onNodeWithTag(ASK_CAMERA_TAG).assertExists()
        pressIcon("Take the photo")
        onNodeWithTag(ASK_CAMERA_TAG).assertDoesNotExist()
        onNodeWithContentDescription("Retake").assertExists()
        press("Stick")
        assertEquals("what are you up to?", stuck?.items?.joinToString(" ") { it.text?.text.orEmpty().trim() })
        assertEquals(1, lens.shots)
    }

    @Test
    fun backClosesAnOpenPopupBeforeTheEditor() = runComposeUiTest {
        editor()
        pressIcon("Line width")
        onNodeWithTag(WIDTH_TAG).assertExists()
        runOnUiThread { input.back() }
        settle()
        onNodeWithTag(WIDTH_TAG).assertDoesNotExist()
        assertNotNull(draft)
        runOnUiThread { input.back() }
        settle()
        assertNull(draft)
    }

    @Test
    fun backInTheCameraClosesOnlyTheCameraAndKeepsTheQuestion() = runComposeUiTest {
        editor()
        ask("where are you?")
        press("Take photo")
        runOnUiThread { input.back() }
        settle()
        onNodeWithTag(ASK_CAMERA_TAG).assertDoesNotExist()
        assertEquals("where are you?", draft?.ask?.question)
        assertNull(draft?.ask?.shot)
    }

    @Test
    fun aRefusedCameraIsNamedAndKeepsTheQuestion() = runComposeUiTest {
        lens.grants = false
        editor()
        ask("how are you doing?")
        press("Take photo")
        onNodeWithTag(ASK_CAMERA_TAG).assertDoesNotExist()
        onNodeWithText("The exchange needs the camera").assertExists()
        assertEquals("how are you doing?", draft?.ask?.question)
    }

    @Test
    fun anOwnQuestionReplacesTheReadyOneAndStopsAtItsLobe() = runComposeUiTest {
        editor()
        ask("what are you up to?")
        press("your own question")
        onNodeWithTag(ASK_FIELD_TAG).performTextInput("tea?")
        settle()
        assertEquals("tea?", draft?.ask?.question)
        repeat(60) {
            onNodeWithTag(ASK_FIELD_TAG).performTextInput(" word")
            mainClock.advanceTimeByFrame()
        }
        val held = checkNotNull(draft).ask.question
        assertTrue(held.startsWith("tea? word") && held.length < "tea?".length + 60 * " word".length, held)
    }

    @Test
    fun typingLeavesOnlyTheFirstChipRowUntilTheKeyboardCloses() = runComposeUiTest {
        val keyboard = SlidingKeyboard()
        editor(keyboard = keyboard)
        toExchange()
        press("your own question")
        keyboard.stand(270)
        onNodeWithTag(ASK_FIELD_TAG).performTextInput("tea?")
        settle()
        onNodeWithText("where are you?").assertExists()
        onNodeWithText("what are you up to?").assertExists()
        onNodeWithText("how are you doing?").assertDoesNotExist()
        onNodeWithText("your own question").assertDoesNotExist()

        keyboard.stand(0)
        settle()
        onNodeWithTag(ASK_FIELD_TAG).assertIsNotFocused()
        onNodeWithText("how are you doing?").assertExists()
        onNodeWithText("your own question").assertExists()
    }

    @Test
    fun aTapOnTheStickerOrTheKeyboardChipFocusesTheQuestionField() = runComposeUiTest {
        editor()
        toExchange()
        onNodeWithTag(ASK_FIELD_TAG).assertIsNotFocused()
        onNodeWithTag(ASK_PAPER_TAG).performTouchInput { click() }
        settle()
        onNodeWithTag(ASK_FIELD_TAG).assertIsFocused()
        onNodeWithTag(ASK_FIELD_TAG).performImeAction()
        settle()
        onNodeWithTag(ASK_FIELD_TAG).assertIsNotFocused()
        press("your own question")
        onNodeWithTag(ASK_FIELD_TAG).assertIsFocused()
    }

    @Test
    fun onANarrowPhoneStickStaysOnOneLineBesideTheRetake() = runComposeUiTest {
        editor()
        ask("what are you up to?")
        press("Take photo")
        pressIcon("Take the photo")
        onNodeWithContentDescription("Retake").assertExists()
        val layouts = mutableListOf<TextLayoutResult>()
        val label = onNodeWithText("Stick", useUnmergedTree = true).fetchSemanticsNode()
        assertNotNull(label.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action).invoke(layouts)
        assertEquals(1, layouts.single().lineCount)
    }

    private fun ComposeUiTest.dragColour(tag: String, from: Float, to: Float) {
        onNodeWithTag(tag).performTouchInput {
            down(percentOffset(from, 0.5f))
            moveTo(percentOffset(to, 0.5f))
            up()
        }
        settle()
    }

    private fun ComposeUiTest.tapOutsideThePopup() {
        onRoot().performTouchInput { click(Offset(340.dp.toPx(), 100.dp.toPx())) }
        settle()
    }

    private fun rgbAt(palette: Palette, share: Float) = palette.colourAt(Offset(share, 0.5f)).toArgb() and 0xFFFFFF

    @Test
    fun aPickedColourPaintsTheNextStrokeAndOnlyATapOutsideClosesThePicker() = runComposeUiTest {
        editor()
        pressIcon("Ink colour")
        dragColour(COLOUR_FIELD_TAG, 0.75f, 0.25f)
        onNodeWithTag(COLOUR_FIELD_TAG).assertExists()
        tapOutsideThePopup()
        onNodeWithTag(COLOUR_FIELD_TAG).assertDoesNotExist()
        onRoot().performTouchInput { swipe(Offset(100.dp.toPx(), 448.dp.toPx()), Offset(260.dp.toPx(), 448.dp.toPx())) }
        settle()
        assertEquals(rgbAt(Palette.FIELD, 0.25f), draft?.items?.single()?.color)
    }

    @Test
    fun theLoupeFollowsAHeldFingerAndLeavesWithIt() = runComposeUiTest {
        editor()
        pressIcon("Ink colour")
        onNodeWithTag(COLOUR_FIELD_TAG).performTouchInput { down(center) }
        settle()
        onNodeWithTag(COLOUR_LOUPE_TAG).assertIsDisplayed()
        onNodeWithTag(COLOUR_FIELD_TAG).performTouchInput { up() }
        settle()
        onNodeWithTag(COLOUR_LOUPE_TAG).assertDoesNotExist()
    }

    @Test
    fun backClosesTheColourPickerAndKeepsTheDraft() = runComposeUiTest {
        editor()
        pressIcon("Ink colour")
        onNodeWithTag(COLOUR_FIELD_TAG).assertExists()
        runOnUiThread { input.back() }
        settle()
        onNodeWithTag(COLOUR_FIELD_TAG).assertDoesNotExist()
        assertNotNull(draft)
    }

    @Test
    fun theTypedWordsTakeTheColourPickedWhileTyping() = runComposeUiTest {
        editor()
        pressIcon("Text")
        onNodeWithTag(PHONE_FIELD_TAG).performTextInput("hi")
        settle()
        pressIcon("Ink colour")
        dragColour(COLOUR_GREYS_TAG, 0.5f, 0.25f)
        assertEquals(rgbAt(Palette.GREYS, 0.25f), draft?.words?.items?.single()?.color)
        dragColour(COLOUR_FIELD_TAG, 0.5f, 0.25f)
        assertEquals(rgbAt(Palette.FIELD, 0.25f), draft?.words?.items?.single()?.color)
        pressIcon("Red ink")
        onNodeWithTag(COLOUR_FIELD_TAG).assertDoesNotExist()
        assertEquals(Ink.INK_RED, draft?.words?.items?.single()?.ink)
        pressIcon("Ink colour")
        pressIcon("Black ink")
        assertNull(draft?.words?.items?.single()?.color)
    }

    @Test
    fun aColourPickedForDrawingLeavesTheTypedWordsAlone() = runComposeUiTest {
        editor()
        draft?.write("hi")
        settle()
        pressIcon("Ink colour")
        dragColour(COLOUR_FIELD_TAG, 0.5f, 0.25f)
        assertEquals(rgbAt(Palette.FIELD, 0.25f), draft?.color)
        assertNull(draft?.words?.items?.single()?.color)
    }

    @Test
    fun aQuickStepToTheExchangeAndBackStillSticksThePlainSticker() = runComposeUiTest {
        editor()
        draft?.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))
        settle()
        onNodeWithTag(EXCHANGE_MODE_TAG).performClick()
        mainClock.advanceTimeByFrame()
        onNodeWithContentDescription("Sticker").performClick()
        settle()
        press("Stick")
        assertNotNull(stuck?.items?.single()?.strokes)
    }

    @Test
    fun theKeyboardStaysUpThroughAModeSwitch() = runComposeUiTest {
        editor()
        pressIcon("Text")
        onNodeWithTag(PHONE_FIELD_TAG).assertIsFocused()
        switchMode(onNodeWithTag(EXCHANGE_MODE_TAG))
        onNodeWithTag(ASK_FIELD_TAG).assertIsFocused()
        switchMode(onNodeWithContentDescription("Sticker"))
        onNodeWithTag(PHONE_FIELD_TAG).assertIsFocused()
    }

    @Test
    fun theKeyboardPutAwayStaysAwayThroughAModeSwitch() = runComposeUiTest {
        editor()
        pressIcon("Text")
        onNodeWithTag(PHONE_FIELD_TAG).performImeAction()
        settle()
        switchMode(onNodeWithTag(EXCHANGE_MODE_TAG))
        onNodeWithTag(ASK_FIELD_TAG).assertIsNotFocused()
        switchMode(onNodeWithContentDescription("Sticker"))
        onNodeWithTag(PHONE_FIELD_TAG).assertIsNotFocused()
    }

    @Test
    fun theExchangeQuestionsNeverShowTheirKeyboardDownRowWhileTheKeyboardStays() = runComposeUiTest {
        editor()
        pressIcon("Text")
        onNodeWithTag(EXCHANGE_MODE_TAG).performSemanticsAction(SemanticsActions.OnClick)
        mainClock.advanceTimeByFrame()
        onNodeWithText("your own question").assertDoesNotExist()
    }

    @Test
    fun theKeyboardSurvivesASwitchBackBeforeTheOtherTabTookIt() = runComposeUiTest {
        editor()
        pressIcon("Text")
        onNodeWithTag(EXCHANGE_MODE_TAG).performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithContentDescription("Sticker").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onNodeWithTag(PHONE_FIELD_TAG).assertIsFocused()
    }

    @Test
    fun theLandedPaperDoesNotChangeItsFaceWhenTheNoteTakesOver() = runComposeUiTest {
        val asking = StickerDraft(Sample.friends, Sample.theo, "Theo", shots = AskFiles()).apply {
            step(camera = true)
            ask.write("where are you?")
        }
        var flying by mutableStateOf(true)
        var landing = Rect.Zero
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                val density = LocalDensity.current
                val scope = rememberCoroutineScope()
                val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                val flight = remember {
                    Flight(scope, density, spec).also {
                        it.slot = Rect(0f, 0f, 300f, 300f)
                        it.card = { Rect(0f, 0f, 320f, 320f) }
                        scope.launch {
                            it.bounds.snapTo(it.slot)
                            it.travel.snapTo(1f)
                        }
                    }
                }
                landing = checkNotNull(flight.landing)
                Box(Modifier.size(400.dp)) {
                    if (flying) {
                        FlyingPaper(asking, flight)
                    } else {
                        val side = with(density) { landing.width.toDp() }
                        NotePaper(asking.art(), Modifier.offset { IntOffset(landing.left.roundToInt(), landing.top.roundToInt()) }.size(side))
                    }
                }
            }
        }
        waitForIdle()
        val flown = onRoot().captureToImage().toPixelMap()
        flying = false
        waitForIdle()
        val stuck = onRoot().captureToImage().toPixelMap()

        val changed = changedInMiddle(flown, stuck, landing)

        assertTrue(changed < 0.02f, "the face changed at the hand-over: ${(changed * 100).roundToInt()}% of the paper's middle")
    }

    private fun changedInMiddle(before: PixelMap, after: PixelMap, paper: Rect): Float {
        val middle = paper.deflate(paper.width * 0.2f)
        val columns = middle.left.toInt() until middle.right.toInt()
        val rows = middle.top.toInt() until middle.bottom.toInt()
        val changed = rows.sumOf { y -> columns.count { x -> channelDistance(before[x, y].toArgb(), after[x, y].toArgb()) > PAPER_TOLERANCE } }
        return changed.toFloat() / (columns.count() * rows.count())
    }

    // A desktop test's click is a mouse, which takes the focus from the field; a finger does not.
    private fun ComposeUiTest.switchMode(button: SemanticsNodeInteraction) {
        button.performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun ComposeUiTest.askForKeyboard() {
        onNodeWithContentDescription("Text").performClick()
        mainClock.advanceTimeBy(500)
    }

    @Test
    fun theModeButtonStaysUnderTheFingerThereAndBack() = runComposeUiTest {
        editor()
        onNodeWithText("Swap").assertDoesNotExist()
        traceFrames(frames = 80, tags = listOf(EXCHANGE_MODE_TAG)) { frame ->
            if (frame == 0) onNodeWithTag(EXCHANGE_MODE_TAG).performClick()
            if (frame == 40) onNodeWithContentDescription("Sticker").performClick()
        }.assertContinuous(bystanders = listOf(EXCHANGE_MODE_TAG))
    }

    @Test
    fun theSheetStaysOneSolidPaperThroughTheSwitchThereAndBack() = runComposeUiTest {
        editor(width = 412.dp)
        val centre = onNodeWithTag("sticker-canvas").fetchSemanticsNode().boundsInRoot.center
        val trace = traceFrames(frames = 2 * SWITCH_FRAMES, tags = listOf("sticker-dock"), pixels = true) { frame ->
            if (frame == 0) onNodeWithTag(EXCHANGE_MODE_TAG).performClick()
            if (frame == SWITCH_FRAMES) onNodeWithText("Sticker").performClick()
        }
        val paper = trace.images.first()[centre.x.toInt(), centre.y.toInt()].toArgb()
        val dock = trace.bounds.getValue("sticker-dock")
        val sheets = trace.images.mapIndexed { frame, image -> sheetOf(image, paper, checkNotNull(dock[frame]).top.toInt()) }
        val solid = minOf(sheets.first().pixels, sheets[SWITCH_FRAMES].pixels)
        sheets.forEachIndexed { frame, sheet ->
            assertTrue(sheet.pixels > solid / 2, "the sheet dissolved in frame $frame: ${sheet.pixels} paper pixels of $solid")
        }
        val edges = listOf<Pair<String, (Rect) -> Float>>("left" to { it.left }, "top" to { it.top }, "right" to { it.right }, "bottom" to { it.bottom })
        for ((name, edge) in edges) {
            val steps = sheets.zipWithNext { from, to -> abs(edge(to.bounds) - edge(from.bounds)) }
            jumpProblem("the $name edge of the sheet", steps)?.let { fail(it) }
        }
    }

    private class SheetPixels(val pixels: Int, val bounds: Rect)

    private fun sheetOf(image: PixelMap, paper: Int, below: Int): SheetPixels {
        var pixels = 0
        var left = image.width
        var top = image.height
        var right = 0
        var bottom = 0
        for (y in 0 until minOf(below, image.height)) {
            for (x in 0 until image.width) {
                if (channelDistance(image[x, y].toArgb(), paper) > PAPER_TOLERANCE) continue
                pixels++
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x + 1)
                bottom = maxOf(bottom, y + 1)
            }
        }
        return SheetPixels(pixels, Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()))
    }

    @Test
    fun theNamedModeButtonsStayUnderTheFingerOnAWiderPhone() = runComposeUiTest {
        editor(width = 412.dp)
        onNodeWithText("Sticker").assertExists()
        traceFrames(frames = 80, tags = listOf(EXCHANGE_MODE_TAG)) { frame ->
            if (frame == 0) onNodeWithTag(EXCHANGE_MODE_TAG).performClick()
            if (frame == 40) onNodeWithText("Sticker").performClick()
        }.assertContinuous(bystanders = listOf(EXCHANGE_MODE_TAG))
    }

    @Test
    fun withoutACameraThereIsNoStepToTheExchange() = runComposeUiTest {
        editor(camera = null)
        onNodeWithTag(EXCHANGE_MODE_TAG).assertDoesNotExist()
    }
}
