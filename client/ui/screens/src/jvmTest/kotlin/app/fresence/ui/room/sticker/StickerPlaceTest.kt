package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.DemoFault
import app.fresence.demo.FaultedAgent
import app.fresence.demo.SampleAgent
import app.fresence.model.AppModel
import app.fresence.model.STICKER_GRID
import app.fresence.model.unpackStrokes
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldMenuOverlay
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.ink
import app.fresence.ui.room.clip.slot
import app.fresence.ui.room.label
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.roomUi
import app.fresence.ui.status.StatusState
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerShape
import kotlinx.coroutines.awaitCancellation
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SETTLED_MS = 2000L
private const val TURN_HALF_MS = 150L
private const val SLOT_SLACK_PX = 3f
private const val SAME_COLOUR = 3f
private val CARD_WIDE = 360.dp
private val CORNER_INSET = 20.dp
private val opensASticker = SemanticsMatcher("opens a sticker") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open the sticker" }

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class StickerPlaceTest : MainClockTest() {
    private val clock = DemoClock()
    private val now = clock.now()
    private val agent = SampleAgent(clock)
    private val menu = HoldMenu()
    private var draft by mutableStateOf<StickerDraft?>(null)
    private val stuck = mutableListOf<Sticker>()
    private val felt = FeltHaptics()
    private var sticks = true
    private var kept: KeptSticker? = null
    private var error = Color.Unspecified
    private val opened = mutableListOf<Int>()

    private fun ComposeUiTest.room(hover: Boolean = true, model: AppModel = agent.model.value): PersonUi {
        mainClock.autoAdvance = false
        val room = checkNotNull(roomUi(model, Sample.friends, now))
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                error = MaterialTheme.colorScheme.error
                val scope = rememberCoroutineScope()
                TileTime(
                    now,
                    LocalHaptics provides felt.haptics,
                    LocalRunner provides rememberRunner(scope),
                    *LocalCardAmbient providesWithMedia CardAmbient(),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        val status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        RoomCards(
                            room,
                            onUpdate = {},
                            onLeave = {},
                            Modifier.width(400.dp),
                            hold = menu,
                            incomingSticker = draft?.takeIf { it.flying || it.inPlace }?.inFlight,
                            onOpenSticker = { _, index, _, _ -> opened += index },
                        )
                        HoldMenuOverlay(menu, status, dims = !hover, hover = hover, onEditCard = {}, onSticker = { friend ->
                            draft = StickerDraft(
                                Sample.friends,
                                friend.account,
                                friend.name,
                                menu.card,
                                null,
                                friend.stickers,
                                inPlace = true,
                                kept = kept,
                            )
                        })
                        draft?.let { open ->
                            StickerDraftLayers(open, onStick = { from, sticker ->
                                assertEquals(from.inFlight.id, sticker.id, "the card cannot tell which note is in flight")
                                stuck += sticker
                                sticks
                            }, onClose = {
                                kept = open.kept
                                draft = null
                            })
                        }
                    }
                }
            }
        }
        settle()
        return room.cards.filterIsInstance<PersonUi>().first { it.account == Sample.theo }
    }

    private fun ComposeUiTest.settle(ms: Long = SETTLED_MS) {
        mainClock.advanceTimeBy(ms)
        waitForIdle()
    }

    private fun ComposeUiTest.hover(name: String) {
        onAllNodesWithText(name).onFirst().performMouseInput { moveTo(center) }
        settle(500)
    }

    private fun ComposeUiTest.hoverCorner(name: String) {
        var node = onAllNodesWithText(name).onFirst().fetchSemanticsNode()
        val wide = with(density) { CARD_WIDE.toPx() }
        while (node.boundsInRoot.width < wide) node = checkNotNull(node.parent) { "no card around $name" }
        val card = node.boundsInRoot
        val inset = with(density) { CORNER_INSET.toPx() }
        onRoot().performMouseInput { moveTo(Offset(card.right - inset, card.bottom - inset)) }
        settle(500)
    }

    private fun ComposeUiTest.openFromOutline() {
        hoverCorner("Theo")
        onNodeWithTag(NEW_STICKER_TAG).performMouseInput { click(Offset(width / 4f, height / 2f)) }
        settle()
    }

    private fun ComposeUiTest.slot(count: Int): Rect = runOnIdle {
        stickerSlot(checkNotNull(draft?.card).boundsInRoot(), density, count + 1)
    }

    private fun ComposeUiTest.paper(): Rect = onNodeWithTag(PLACE_PAPER_TAG).fetchSemanticsNode().boundsInRoot

    @Test
    fun aHoverOnTheStickerCornerOfAFriendsCardShowsTheNewStickerOutlineAndMovingOffHidesIt() = runOnMainClock {
        room()
        onNodeWithTag(NEW_STICKER_TAG).assertDoesNotExist()
        hoverCorner("Theo")
        onNodeWithTag(NEW_STICKER_TAG).assertExists()
        hover("Theo")
        onNodeWithTag(NEW_STICKER_TAG).assertDoesNotExist()
    }

    @Test
    fun aClickWhereTheOutlinePassesBehindAStickerOpensItAndWritesNoNewOne() = runOnMainClock {
        room()
        hoverCorner("Theo")
        val outline = onNodeWithTag(NEW_STICKER_TAG).fetchSemanticsNode().boundsInRoot
        val front = onAllNodes(opensASticker).fetchSemanticsNodes().map { it.boundsInRoot }.minBy { it.left }
        assertTrue(front.left < outline.right, "the outline no longer reaches under the front sticker")
        onRoot().performMouseInput { click(Offset((front.left + outline.right) / 2, front.center.y)) }
        settle()
        assertEquals(1, opened.size, "the sticker did not open")
        assertNull(draft, "a new sticker was started instead")
    }

    @Test
    fun passingOverAFriendsCardAwayFromItsCornerShowsNoNewStickerOutline() = runOnMainClock {
        room()
        hover("Theo")
        onNodeWithTag(NEW_STICKER_TAG).assertDoesNotExist()
    }

    @Test
    fun aTouchScreenShowsNoNewStickerOutlineOnHover() = runOnMainClock {
        room(hover = false)
        hoverCorner("Theo")
        onNodeWithTag(NEW_STICKER_TAG).assertDoesNotExist()
    }

    private fun ComposeUiTest.holdMouseOn(name: String) {
        onAllNodesWithText(name).onFirst().performMouseInput {
            moveTo(center)
            press()
        }
        settle()
    }

    @Test
    fun aMouseOpensNoStickerMenuOnAFriendsCardByAHoldOrARightClick() = runOnMainClock {
        room()
        holdMouseOn("Theo")
        assertFalse(menu.open, "a hold opened the menu")
        onAllNodesWithText("Theo").onFirst().performMouseInput { release() }
        onAllNodesWithText("Theo").onFirst().performMouseInput { rightClick() }
        settle()
        assertFalse(menu.open, "a right click opened the menu")
    }

    @Test
    fun aMouseStillOpensTheMenuOfTheOwnCardByAHoldAndARightClick() = runOnMainClock {
        room()
        holdMouseOn(Sample.ME_NAME)
        assertTrue(menu.open, "a hold did not open the menu")
        onAllNodesWithText(Sample.ME_NAME).onFirst().performMouseInput { release() }
        runOnIdle { menu.dismiss() }
        settle()
        onAllNodesWithText(Sample.ME_NAME).onFirst().performMouseInput { rightClick() }
        settle()
        assertTrue(menu.open, "a right click did not open the menu")
    }

    @Test
    fun aStickerTheServerRefusedIsOutlinedInTheErrorColourAndSaidNotSent() = runOnMainClock {
        room(model = FaultedAgent(clock, agent.model.value, setOf(DemoFault.STICKER_REFUSED), servesAgent = true).model.value)
        val image = onNodeWithContentDescription("Not sent", substring = true).captureToImage().toPixelMap()
        val red = (0 until image.height).sumOf { y -> (0 until image.width).count { x -> oklabDistance(image[x, y], error) < SAME_COLOUR } }
        assertTrue(red >= image.width, "$red error coloured pixels on a refused note ${image.width} wide")
    }

    @Test
    fun aSentStickerHasNoErrorOutline() = runOnMainClock {
        room()
        onAllNodes(hasContentDescription("Not sent", substring = true)).assertCountEquals(0)
    }

    @Test
    fun theOutlineGrowsAPaperAboveTheCardAndTypedTextIsStuckIntoTheSameSlot() = runOnMainClock {
        val theo = room()
        openFromOutline()
        val home = slot(theo.stickers.size)
        assertTrue(paper().center.y < home.top, "the open paper stands above its slot: ${paper()} over $home")
        onNodeWithTag("sticker-place-field").performTextInput("lunch?")
        settle(100)
        onNodeWithText("Stick").performClick()
        settle()
        assertEquals("lunch?", stuck.single().items.single().text?.text?.trim())
        assertTrue((paper().center - home.center).getDistance() < SLOT_SLACK_PX, "the paper rests in the slot: ${paper()} vs $home")
    }

    @Test
    fun aStickerThatCouldNotBeStuckIsRejected() = runOnMainClock {
        sticks = false
        room()
        openFromOutline()
        onNodeWithTag("sticker-place-field").performTextInput("lunch?")
        settle(100)
        onNodeWithText("Stick").performClick()
        settle()
        assertEquals(listOf(Haptic.STICKER_LANDED, Haptic.SEND_FAILED), felt.played.takeLast(2))
        onNodeWithText("Stick").assertIsEnabled()
    }

    @Test
    fun aStickerStillWaitingForTheServerLetsHoverAndClicksThrough() = runOnMainClock {
        mainClock.autoAdvance = false
        var hovered: Offset? = null
        var pressed: Offset? = null
        val waiting = StickerDraft(Sample.friends, Sample.theo, "Theo", inPlace = true)
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                val scope = rememberCoroutineScope()
                TileTime(now, LocalRunner provides rememberRunner(scope), *LocalCardAmbient providesWithMedia CardAmbient()) {
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier.fillMaxSize().pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val at = event.changes.first().position
                                        if (event.type == PointerEventType.Press) pressed = at else hovered = at
                                    }
                                }
                            },
                        )
                        StickerDraftLayers(waiting, onStick = { _, _ -> awaitCancellation() }, onClose = {})
                    }
                }
            }
        }
        settle()
        onNodeWithTag("sticker-place-field").performTextInput("lunch?")
        settle(100)
        val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 1f }.map { it.center }
        onNodeWithText("Stick").performClick()
        settle()
        for (at in controls + paper().center + Offset(10f, 10f)) {
            onRoot().performMouseInput { moveTo(at) }
            settle(100)
            assertEquals(at, hovered, "the waiting sticker eats the hover at $at")
            onRoot().performMouseInput {
                press()
                release()
            }
            settle(100)
            assertEquals(at, pressed, "the waiting sticker eats the click at $at")
        }
    }

    @Test
    fun aClickOnTheDimBesideAnEmptyPaperPutsItBackAndCloses() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithTag(PLACE_DIM_TAG).performMouseInput { click(Offset(10f, 10f)) }
        settle()
        assertNull(draft)
        assertTrue(stuck.isEmpty())
    }

    @Test
    fun aClickOnTheDimBesideAWrittenPaperClosesItAndTheNextOpenRestoresTheWriting() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithTag("sticker-place-field").performTextInput("hi")
        settle(100)
        onNodeWithTag(PLACE_DIM_TAG).performMouseInput { click(Offset(10f, 10f)) }
        settle()
        assertNull(draft)
        openFromOutline()
        onNodeWithText("Stick").assertDoesNotExist()
        onNodeWithTag("sticker-restore").performClick()
        settle()
        assertEquals("hi", draft?.words?.typed)
        onNodeWithText("Stick").assertExists()
    }

    @Test
    fun stickStaysGreyOnAnEmptyPaperAndTurnsOnWithWritingWhileTheToolsStayPut() = runOnMainClock {
        room()
        openFromOutline()
        val marker = onNodeWithContentDescription("Marker").fetchSemanticsNode().boundsInRoot
        onNode(hasText("Stick") and hasClickAction()).assertIsNotEnabled()
        onNodeWithTag("sticker-place-field").performTextInput("a")
        settle()
        onNode(hasText("Stick") and hasClickAction()).assertIsEnabled()
        assertEquals(marker, onNodeWithContentDescription("Marker").fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun theNewStickerOutlineLeavesTheCardsStickersInPlace() = runOnMainClock {
        room()
        val notes = { onAllNodes(opensASticker).fetchSemanticsNodes().map { it.boundsInRoot } }
        val before = notes()
        assertTrue(before.isNotEmpty(), "Theo's card has stickers in the sample")
        hoverCorner("Theo")
        onNodeWithTag(NEW_STICKER_TAG).assertExists()
        assertEquals(before, notes())
    }

    @Test
    fun theEraserRemovesWhatThePenDrew() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithContentDescription("Red ink").performClick()
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(40f, 20f))
            release()
        }
        settle()
        assertEquals(Ink.INK_RED, draft?.items?.single()?.ink)
        onNodeWithContentDescription("Eraser").performClick()
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(20f, 10f))
            release()
        }
        settle()
        assertTrue(draft?.items.isNullOrEmpty())
    }

    @Test
    fun aSecondClickOnThePickedInkTakesTheNextWidthAndNamesIt() = runOnMainClock {
        room()
        openFromOutline()
        repeat(2) { onNodeWithContentDescription("Red ink").performClick() }
        settle()
        assertEquals(MarkerWidths[2], draft?.width)
        onNodeWithContentDescription("Red ink").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Broad marker"))
    }

    @Test
    fun aCardWithNoRoomAboveOpensThePaperBelowItsSlot() {
        val density = Density(1f)
        val home = Rect(Offset(600f, 120f), Size(44f, 44f))
        val area = Size(1100f, 700f)
        val paper = density.placeCentre(home, area, Size(400f, 110f))
        assertTrue(paper.y - 90f > home.bottom, "the paper opens under the slot: $paper, slot $home")
        val roomy = density.placeCentre(home.translate(0f, 400f), area, Size(400f, 110f))
        assertTrue(roomy.y + 90f < home.top + 400f, "with room above it stays above: $roomy")
    }

    @Test
    fun aPastedSentenceWrapsInsideTheInPlacePaper() = runOnMainClock {
        val sentence = "tired of the grey Monday, come to the lake with us on Sunday morning"
        room()
        openFromOutline()
        onNodeWithTag("sticker-place-field").performTextInput(sentence)
        settle(100)
        val frame = assertNotNull(draft?.words?.frame)
        assertTrue(frame.size.width < STICKER_GRID && frame.size.height < STICKER_GRID, "the words take ${frame.size}")
        onNodeWithText("Stick").performClick()
        settle()
        val lines = stuck.single().items.map { it.text!!.text.trim() }
        assertTrue(lines.size > 1, "one line: $lines")
        assertEquals(sentence, lines.joinToString(" "))
    }

    @Test
    fun aPasteTooLongForTheInPlacePaperIsRefusedAndSaidFull() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithTag("sticker-place-field").performTextInput("hi ")
        settle(100)
        onNodeWithTag("sticker-place-field").performTextInput("and then we walk very far ".repeat(40))
        settle(100)
        assertEquals("hi ", draft?.words?.typed)
        onNodeWithText("The sticker is full").assertExists()
    }

    @Test
    fun undoAndRedoWalkThroughWordsAndStrokes() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithContentDescription("Undo").assertIsNotEnabled()
        onNodeWithContentDescription("Redo").assertIsNotEnabled()
        "see you".forEach { onNodeWithTag("sticker-place-field").performTextInput(it.toString()) }
        settle(100)
        onNodeWithContentDescription("Marker").performClick()
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(30f, 20f))
            release()
        }
        settle(100)
        fun state() = draft!!.words.typed to draft!!.items.size
        assertEquals("see you" to 1, state())
        val back = List(3) {
            onNodeWithContentDescription("Undo").performClick()
            settle(100)
            state()
        }
        assertEquals(listOf("see you" to 0, "see " to 0, "" to 0), back)
        onNodeWithContentDescription("Undo").assertIsNotEnabled()
        onNodeWithContentDescription("Redo").performClick()
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Y) } }
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Z) } } }
        settle(100)
        assertEquals("see you" to 1, state())
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        onNodeWithTag("sticker-place-field").performTextInput("!")
        settle(100)
        onNodeWithContentDescription("Redo").assertIsNotEnabled()
    }

    private fun ComposeUiTest.strokeOnPaper(by: Offset, button: MouseButton = MouseButton.Primary) {
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
            moveTo(center)
            press(button)
            repeat(4) { moveBy(by / 4f) }
            release(button)
        }
        settle(100)
    }

    @Test
    fun theRightButtonErasesAndLeavesTheMarkerPicked() = runOnMainClock {
        room()
        openFromOutline()
        strokeOnPaper(Offset(40f, 20f))
        assertEquals(1, draft!!.items.size)
        strokeOnPaper(Offset(20f, 10f), MouseButton.Secondary)
        assertTrue(draft!!.items.isEmpty(), "the right button left the stroke")
        assertEquals(StickerTool.PEN, draft!!.tool)
        strokeOnPaper(Offset(40f, 20f), MouseButton.Tertiary)
        assertTrue(draft!!.items.isEmpty(), "the wheel button drew")
        onNodeWithContentDescription("Undo").performClick()
        settle(100)
        assertEquals(1, draft!!.items.size)
    }

    @Test
    fun theWheelOverThePaperAndTheBracketsChangeTheWidth() = runOnMainClock {
        room()
        openFromOutline()
        val start = draft!!.width
        fun wheel(notches: Float) {
            onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
                moveTo(center)
                scroll(notches)
            }
            settle(100)
        }
        wheel(-1f)
        val wider = draft!!.width
        assertTrue(wider > start, "a notch up left $wider")
        repeat(40) { wheel(-1f) }
        assertEquals(widthAt(1f), draft!!.width)
        repeat(60) { wheel(1f) }
        assertEquals(widthAt(0f), draft!!.width)
        fun type(sign: Char) = runOnIdle {
            listOf(KeyEventType.KeyDown, KeyEventType.KeyUp).map { draft!!.takesKey(KeyEvent(Key.LeftBracket, it, sign.code)) {} }
        }
        assertEquals(listOf(true, true), type(']'))
        assertTrue(draft!!.width > widthAt(0f))
        type('[')
        assertEquals(widthAt(0f), draft!!.width)
        assertEquals(listOf(false, false), type('\u0445'), "a Russian letter on the bracket key is text")
        onNodeWithTag("sticker-place-field").performTextInput("a")
        settle(100)
        assertEquals(listOf(false, false), type('['), "a bracket inside a text is text")
    }

    @Test
    fun shiftDrawsAStraightLine() = runOnMainClock {
        room()
        openFromOutline()
        onRoot().performKeyInput { keyDown(Key.ShiftLeft) }
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(20f, -30f))
            moveBy(Offset(20f, 32f))
            release()
        }
        onRoot().performKeyInput { keyUp(Key.ShiftLeft) }
        settle(100)
        val line = assertNotNull(draft!!.items.single().strokes?.let(::unpackStrokes)).single().points
        assertEquals(2, line.size, "not a line: $line")
        assertEquals(line.first().y, line.last().y)
    }

    @Test
    fun theCursorFollowsTheMouseOverThePaperAndLeavesWithIt() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput { moveTo(center) }
        settle(100)
        val over = assertNotNull(draft!!.mouse)
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
            press()
            moveBy(Offset(30f, 0f))
        }
        settle(100)
        assertTrue(assertNotNull(draft!!.mouse).x > over.x + 20f, "the cursor stayed while drawing")
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput { release() }
        onRoot().performMouseInput { moveTo(Offset(1f, 1f)) }
        settle(100)
        assertNull(draft!!.mouse)
    }

    @Test
    fun theMouseCarriesTheWordsOfTheInPlacePaper() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithTag("sticker-place-field").performTextInput("lunch?")
        settle(100)
        val before = assertNotNull(draft?.words?.frame).center
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(0f, 20f))
            moveBy(Offset(0f, 20f))
            release()
        }
        settle(100)
        assertTrue(assertNotNull(draft?.words?.frame).center.y > before.y + 50f, "the words stayed at $before")
        assertNotNull(draft)
    }

    @Test
    fun textTypedAfterPickingAPaperLandsOnTheNote() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithContentDescription("Blue paper").performMouseInput { click() }
        settle()
        onNodeWithTag(PLACE_PAPER_TAG).performMouseInput { click() }
        settle()
        onNode(isFocused()).performTextInput("word")
        settle(100)
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        settle()
        assertEquals("word", stuck.single().items.firstNotNullOf { it.text }.text.trim())
    }

    @Test
    fun textTypedAfterPickingAnInkFromTheKeyboardLandsOnTheNote() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithContentDescription("Red ink").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithContentDescription("Red ink").performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals(Ink.INK_RED, draft?.ink)
        onNode(isFocused()).performTextInput("word")
    }

    @Test
    fun theInPlacePaperOpensWithTheMarkerPicked() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithContentDescription("Marker").assertIsSelected()
        assertEquals(StickerTool.PEN, draft?.tool)
    }

    @Test
    fun aKindPickRingsThePickedPaperAtOnceNotAfterTheTurn() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithContentDescription("Blue paper").performClick()
        mainClock.advanceTimeByFrame()
        onNodeWithContentDescription("Blue paper").assertIsSelected()
    }

    @Test
    fun aKindPickTurnsThePaperAndSwapsItsKindHalfway() = runOnMainClock {
        room()
        openFromOutline()
        onNodeWithContentDescription("Blue paper").performClick()
        mainClock.advanceTimeBy(TURN_HALF_MS / 2)
        assertEquals(Paper.PAPER_YELLOW, draft?.paper)
        settle(TURN_HALF_MS * 2)
        assertEquals(Paper.PAPER_BLUE, draft?.paper)
        assertEquals(StickerShape.STICKER_SHAPE_UNSPECIFIED, draft?.shape)
    }
}
