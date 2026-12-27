package app.fresence.ui.rooms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.card.cat.CAT_HEAD_TAG
import app.fresence.card.cat.CatAct
import app.fresence.card.cat.LocalRoomCat
import app.fresence.card.cat.RoomCat
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.LocalRoomStill
import app.fresence.card.tile.RoomStillness
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountName
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.cat.CatDirector
import app.fresence.ui.cat.CatRoom
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.HoldMenu
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.OpenLayers
import app.fresence.uikit.PageBack
import app.fresence.uikit.captureToImage
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val CARD = "card"
private const val FRAME = 16L
private const val LOOKING = 2_000L
private const val WHOLE_VISIT = 9_000L
private const val HOLD = 900L
private const val SLIDE_FRAMES = 40
private const val SETTLE_FRAMES = 38
private const val NUDGE = 1f
private const val BESIDE = 4
private const val SWAY = 4f
private const val BATTERY = "34%"
private const val LOAD = "23"
private const val STEP = 100L
private const val NUMBER_VISIT_STEPS = 110
private const val SAME_COLOR = 0.02f
private const val LEAVES = 1_600L
private const val DUCKS = 600L
private const val LONG_NAME = "Theodore Maximilian Featherstonehaugh the Third of Somewhere"

@OptIn(ExperimentalTestApi::class)
class CatStageTest : MainClockTest() {
    private val felt = FeltHaptics()
    private val menu = HoldMenu()
    private val scroll = ScrollState(0)
    private var cat by mutableStateOf(RoomCat())
    private val ambient = CardAmbient()
    private var person by mutableStateOf(theo())
    private var fontScale by mutableFloatStateOf(1f)
    private var furColor = Color.Unspecified
    private val stillness = RoomStillness()
    private val layers = OpenLayers()
    private val director = CatDirector(SampleAgent(DemoClock()), DemoClock())
    private var layerOpen by mutableStateOf(false)
    private var width by mutableStateOf(360.dp)
    private val pageShown = mutableStateOf(true)
    private val screen = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private fun sample(chosen: (PersonUi) -> Boolean): PersonUi {
        val clock = DemoClock()
        val room = checkNotNull(roomUi(SampleAgent(clock).model.value, Sample.friends, clock.now()))
        return room.cards.filterIsInstance<PersonUi>().first(chosen)
    }

    private fun theo() = sample { it.card.name.value == "Theo" }

    private fun me() = sample { it.me }

    private fun visitOwn(block: ComposeUiTest.() -> Unit) {
        person = theo().copy(me = true)
        visit(block = block)
    }

    private fun visit(window: Dp = 300.dp, neighbour: PersonUi? = null, act: CatAct = CatAct.TAPS, looking: Long = LOOKING, block: ComposeUiTest.() -> Unit) =
        runComposeUiTest {
            mainClock.autoAdvance = false
            setContent {
                MaterialTheme(typography = fresenceTypography()) {
                    furColor = MaterialTheme.colorScheme.primary
                    val runner = rememberRunner(rememberCoroutineScope())
                    TileTime(
                        DemoClock().now(),
                        LocalRunner provides runner,
                        LocalHaptics provides felt.haptics, LocalRoomCat provides cat,
                        LocalDensity provides Density(1f, fontScale),
                        LocalRoomStill provides stillness,
                        LocalPageBack provides PageBack(layers = layers),
                        LocalLifecycleOwner provides screen,
                        LocalTilesShown provides pageShown,
                        *LocalCardAmbient providesWithMedia ambient,
                    ) {
                        CatRoom(director, "friends", { menu.open }, { scroll.isScrollInProgress }) {
                            Column(stillness.watcher.width(width).height(window).verticalScroll(scroll)) {
                                PersonCard(person, Modifier.testTag(CARD), hold = menu)
                                neighbour?.let { PersonCard(it, hold = menu) }
                                Spacer(Modifier.height(900.dp))
                            }
                        }
                        BackHandler(layerOpen) {}
                    }
                }
            }
            mainClock.advanceTimeBy(LOOKING)
            assertTrue(runOnIdle { cat.play(act) }, "the card gave no seat")
            mainClock.advanceTimeBy(looking)
            block()
        }

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.battery(): Rect = onNodeWithText(BATTERY, substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.furMiddle(): Float {
        val card = bounds(CARD)
        val row = (bounds(CARD_ROW_TAG).top - card.top).toInt()
        val pixels = onNodeWithTag(CARD).captureToImage().toPixelMap()
        val fur = (row - 12..row - 3).flatMap { y -> (0 until pixels.width).filter { x -> oklabDistance(pixels[x, y], furColor) < SAME_COLOR } }
        return card.left + fur.average().toFloat()
    }

    private fun ComposeUiTest.press(at: Offset, heldMs: Long = 40): Float {
        val card = bounds(CARD)
        onNodeWithTag(CARD).performTouchInput { down(at - card.topLeft) }
        mainClock.advanceTimeBy(heldMs)
        onNodeWithTag(CARD).performTouchInput { up() }
        val rest = battery().top
        return (1..SETTLE_FRAMES).maxOf {
            mainClock.advanceTimeBy(FRAME)
            abs(battery().top - rest)
        }
    }

    @Test
    fun aTapOnTheHeadDoesNotOpenTheCard() = visit {
        val closed = bounds(CARD).height
        val nudge = press(bounds(CAT_HEAD_TAG).center)
        assertTrue(nudge > NUDGE, "the cat did not answer the tap")
        assertEquals(closed, bounds(CARD).height)
        assertEquals(listOf(Haptic.CAT_PETTED), felt.played)
    }

    @Test
    fun aTapJustBesideTheHeadOpensTheCard() = visit {
        val closed = bounds(CARD).height
        val head = bounds(CAT_HEAD_TAG)
        press(Offset(head.left - BESIDE * density.density, head.center.y))
        assertTrue(bounds(CARD).height > closed, "the card stayed closed")
    }

    @Test
    fun holdingTheHeadOpensNoMenu() = visitOwn {
        val nudge = press(bounds(CAT_HEAD_TAG).center, HOLD)
        assertTrue(nudge > NUDGE, "the cat did not answer the hold")
        assertFalse(menu.open)
    }

    @Test
    fun holdingTheCardJustBesideTheHeadOpensTheMenu() = visitOwn {
        val head = bounds(CAT_HEAD_TAG)
        press(Offset(head.left - BESIDE * density.density, head.center.y), HOLD)
        assertTrue(menu.open)
    }

    @Test
    fun theCatLeavesAHeldCardAndGetsNoSeatOnItWhileItIsHeld() = visitOwn {
        val head = bounds(CAT_HEAD_TAG)
        press(Offset(head.left - BESIDE * density.density, head.center.y), HOLD)
        assertTrue(menu.open)
        assertFalse(cat.out, "the cat stayed on the held card")
        assertFalse(runOnIdle { cat.play(CatAct.TAPS) }, "the held card gave the cat a seat")
        runOnIdle { menu.dismiss() }
        mainClock.advanceTimeBy(LOOKING)
        assertTrue(runOnIdle { cat.play(CatAct.TAPS) }, "the cat cannot come back to the card")
    }

    @Test
    fun aRightClickOnTheHeadOpensNoMenu() = visitOwn {
        val at = bounds(CAT_HEAD_TAG).center - bounds(CARD).topLeft
        onNodeWithTag(CARD).performMouseInput { rightClick(at) }
        mainClock.advanceTimeBy(600)
        assertFalse(menu.open)
    }

    @Test
    fun aDragThatStartsOnTheHeadScrollsTheList() = visit {
        val at = bounds(CAT_HEAD_TAG).center - bounds(CARD).topLeft
        onNodeWithTag(CARD).performTouchInput {
            down(at)
            repeat(10) { moveBy(Offset(0f, -8f)) }
            up()
        }
        mainClock.advanceTimeBy(FRAME)
        assertTrue(scroll.value > 0, "the list did not scroll")
    }

    @Test
    fun aPressOnTheHeadOrBesideItDoesNotSendTheCatAway() = visit {
        press(bounds(CAT_HEAD_TAG).center)
        mainClock.advanceTimeBy(DUCKS)
        assertTrue(cat.out, "a tap on the head sent the cat away")

        val head = bounds(CAT_HEAD_TAG)
        press(Offset(head.left - BESIDE * density.density, head.center.y))
        mainClock.advanceTimeBy(DUCKS)
        assertTrue(cat.out, "a tap beside the head sent the cat away")
    }

    private fun ComposeUiTest.scrollBy(by: Float) {
        runOnIdle { scroll.dispatchRawDelta(by) }
        mainClock.advanceTimeBy(FRAME * 2)
    }

    @Test
    fun theCatRidesWithItsCardAndIsGoneOnceTheCardIsScrolledOut() = visit {
        val seated = bounds(CAT_HEAD_TAG).bottom - bounds(CARD_ROW_TAG).top
        scrollBy(20f)
        assertEquals(seated, bounds(CAT_HEAD_TAG).bottom - bounds(CARD_ROW_TAG).top, 1f)
        assertTrue(cat.out, "a short scroll sent the cat away")

        scrollBy(600f)
        assertFalse(cat.out, "the cat stayed on a card nobody sees")
    }

    @Test
    fun atHomeTheCatStaysThroughATapAndAScrollAndLeavesAHeldCard() = runSkikoOnMainClock(Size(400f, 800f)) {
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val clock = DemoClock()
        val app = AppState(SampleAgent(clock), "0.30.1", actions) {}
        setContent { CompositionLocalProvider(LocalRoomCat provides cat) { TestShell(app, BarePlatform(), actions, computer = false, clock = clock) } }
        waitForIdle()
        mainClock.autoAdvance = false
        assertTrue(runOnIdle { cat.play(CatAct.TAPS) }, "no card at home gave a seat")
        mainClock.advanceTimeBy(LOOKING)
        val beside = { bounds(CAT_HEAD_TAG).let { Offset(it.left - BESIDE, it.center.y) } }

        onRoot().performTouchInput { down(beside()) }
        mainClock.advanceTimeBy(FRAME * 3)
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(DUCKS)
        assertTrue(cat.out, "a tap on the card sent the cat away")

        val seated = bounds(CAT_HEAD_TAG).top
        onRoot().performTouchInput { down(beside()) }
        repeat(6) {
            onRoot().performTouchInput { moveBy(Offset(0f, -8f)) }
            mainClock.advanceTimeBy(FRAME)
        }
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(DUCKS)
        assertTrue(cat.out, "a scroll sent the cat away")
        assertTrue(bounds(CAT_HEAD_TAG).top < seated - 10, "the room did not scroll")

        onRoot().performTouchInput { down(beside()) }
        mainClock.advanceTimeBy(HOLD)
        assertFalse(cat.out, "the cat stayed under the hold menu")
        onRoot().performTouchInput { up() }
    }

    @Test
    fun aMouseOverTheCatDoesNotSendItAway() = visit {
        val at = bounds(CAT_HEAD_TAG).center - bounds(CARD).topLeft
        onNodeWithTag(CARD).performMouseInput {
            moveTo(at)
            moveTo(at + Offset(60f, 0f))
        }
        mainClock.advanceTimeBy(DUCKS)
        assertTrue(cat.out, "the mouse sent the cat away")
    }

    @Test
    fun aPanelOpenedOverTheRoomSendsTheCatAway() = visit {
        layerOpen = true
        mainClock.advanceTimeBy(DUCKS)
        assertFalse(cat.out, "the cat is still out")

        layerOpen = false
        mainClock.advanceTimeBy(FRAME * 2)
        assertFalse(layers.any)
    }

    @Test
    fun theCatStaysOnItsTileWhileTheTileSlides() = visit {
        val start = battery().left
        val seated = furMiddle() - battery().center.x
        val headSeated = bounds(CAT_HEAD_TAG).center.x - battery().center.x
        person = person.withRow { if (it.place?.col == 0) Place(col = 0, row = 0, cols = 2, rows = 1) else Place(col = 2, row = 0, cols = 1, rows = 1) }
        val gaps = List(SLIDE_FRAMES) {
            mainClock.advanceTimeBy(FRAME)
            abs(furMiddle() - battery().center.x - seated)
        }
        assertTrue(start - battery().left > 70, "the tile did not slide")
        assertTrue(gaps.max() <= SWAY, "the cat left its tile by ${gaps.max()} px")
        assertTrue(abs(bounds(CAT_HEAD_TAG).center.x - battery().center.x - headSeated) <= SWAY, "the head takes taps beside the cat")
    }

    @Test
    fun theCatStaysOnItsTileWhileTheHeaderGrowsWithTheFont() = visit {
        val row = bounds(CARD_ROW_TAG).top
        val seated = bounds(CAT_HEAD_TAG).bottom - row
        fontScale = 1.3f
        mainClock.advanceTimeBy(FRAME * 4)
        assertTrue(bounds(CARD_ROW_TAG).top - row > 4, "the header did not grow")
        assertEquals(seated, bounds(CAT_HEAD_TAG).bottom - bounds(CARD_ROW_TAG).top, 1f)
    }

    @Test
    fun theTileIsBackInItsPlaceAfterTheVisit() {
        var before = Rect.Zero
        visit {
            press(bounds(CAT_HEAD_TAG).center)
            mainClock.advanceTimeBy(WHOLE_VISIT)
            before = battery()
            assertFalse(cat.out, "the cat is still out")
            assertTrue(runOnIdle { cat.play(CatAct.TAPS) })
            mainClock.advanceTimeBy(LOOKING)
            repeat(3) { press(bounds(CAT_HEAD_TAG).center) }
            mainClock.advanceTimeBy(WHOLE_VISIT)
            assertFalse(cat.out, "the cat is still out")
            assertEquals(before, battery())
        }
    }

    @Test
    fun aCatThatIsOutIsNotCalledASecondTime() = visit {
        assertFalse(cat.play(CatAct.TAPS))
    }

    @Test
    fun aCatSentAwayMidVisitIsCalledAgainAtOnceAndAnswersTaps() = visit {
        press(bounds(CAT_HEAD_TAG).center)
        runOnIdle {
            cat.sendAway()
            assertFalse(cat.out, "the cat is still out")
            assertTrue(cat.play(CatAct.TAPS), "the cat did not come again")
        }
        mainClock.advanceTimeBy(LOOKING)
        assertTrue(press(bounds(CAT_HEAD_TAG).center) > NUDGE, "the cat did not answer the tap")
    }

    @Test
    fun anotherCatGivenToTheRoomFindsTheSameSeats() = visit {
        runOnIdle { cat = RoomCat() }
        mainClock.advanceTimeBy(LOOKING)
        assertTrue(runOnIdle { cat.play(CatAct.TAPS) }, "the card gave the new cat no seat")
        mainClock.advanceTimeBy(LOOKING)
        assertTrue(press(bounds(CAT_HEAD_TAG).center) > NUDGE, "the tile does not move with the new cat")
    }

    @Test
    fun theCatCalledAgainComesToAnotherCard() = visit(window = 600.dp, neighbour = theo()) {
        val first = bounds(CAT_HEAD_TAG)
        runOnIdle {
            cat.sendAway()
            assertTrue(cat.play(CatAct.TAPS), "the cat did not come again")
        }
        mainClock.advanceTimeBy(LOOKING)
        assertTrue(bounds(CAT_HEAD_TAG).top > first.bottom, "the cat came to the same card")
    }

    private fun ComposeUiTest.texts(): List<String> = onAllNodes(hasAnyAncestor(hasTestTag(CARD)) and !hasTestTag(CAT_HEAD_TAG), useUnmergedTree = true)
        .fetchSemanticsNodes()
        .map { node -> node.config.map { (key, value) -> if (key == SemanticsProperties.Text) "$value" else key.name }.sorted().joinToString() }
        .filter { it.isNotEmpty() }

    private fun ComposeUiTest.load(): Rect = onNodeWithText(LOAD, substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.drawnIn(area: Rect): List<Color> {
        val at = area.translate(-bounds(CARD).topLeft)
        val pixels = onNodeWithTag(CARD).captureToImage().toPixelMap()
        return (at.top.toInt() until at.bottom.toInt()).flatMap { y -> (at.left.toInt() until at.right.toInt()).map { x -> pixels[x, y] } }
    }

    private fun ComposeUiTest.isGone(value: Rect): Boolean = drawnIn(value).let { drawn -> drawn.all { oklabDistance(it, drawn.first()) < SAME_COLOR } }

    @Test
    fun aValueTheCatKnocksOffKeepsItsTextAndComesBackToItsPlace() {
        person = me()
        visit(act = CatAct.NUMBER, looking = FRAME) {
            val value = load()
            val drawn = drawnIn(value)
            val texts = texts()
            val gone = List(NUMBER_VISIT_STEPS) {
                mainClock.advanceTimeBy(STEP)
                assertEquals(texts, texts())
                isGone(value)
            }
            assertTrue(gone.any { it }, "the value never fell")
            assertFalse(cat.out, "the cat is still out")
            assertEquals(drawn, drawnIn(value))
        }
    }

    @Test
    fun aCatSentAwayWhileTheValueIsGoneLeavesItInItsPlace() {
        person = me()
        visit(act = CatAct.NUMBER, looking = FRAME) {
            val value = load()
            val drawn = drawnIn(value)
            var steps = 0
            while (!isGone(value) && steps++ < NUMBER_VISIT_STEPS) mainClock.advanceTimeBy(STEP)
            assertTrue(isGone(value), "the value never fell")
            runOnIdle { cat.sendAway() }
            mainClock.advanceTimeBy(FRAME * 2)
            assertEquals(drawn, drawnIn(value))
        }
    }

    @Test
    fun aCatListeningToMusicLeavesWhenItStops() {
        person = me()
        visit(act = CatAct.TAIL) {
            person = person.copy(card = person.card.copy(row = person.card.row.map(::paused)))
            mainClock.advanceTimeBy(LEAVES)
            assertFalse(cat.out, "the cat is still out")
        }
    }

    @Test
    fun aCatWhoseTileIsRemovedLeavesWithIt() = visit {
        person = person.copy(card = person.card.copy(row = emptyList()))
        mainClock.advanceTimeBy(LEAVES)
        assertFalse(cat.out, "the cat is still out")
    }

    @Test
    fun aCatLeavesWhenTheNameGrowsIntoItsPlace() = visit {
        person = person.copy(card = person.card.copy(name = AccountName(LONG_NAME)))
        mainClock.advanceTimeBy(LEAVES)
        assertFalse(cat.out, "the cat covers the name")
    }

    @Test
    fun aCatLeavesWhenItsTileGetsTooNarrow() = visit {
        width = 240.dp
        mainClock.advanceTimeBy(LEAVES)
        assertFalse(cat.out, "the cat hangs over the side of its tile")
    }

    @Test
    fun aHiddenWindowEndsTheVisitAtOnce() = visit {
        runOnIdle {
            screen.lifecycle.currentState = Lifecycle.State.CREATED
            assertFalse(cat.out, "the cat waits for the window to come back")
        }
    }

    @Test
    fun aCardOfARoomThatIsNotShownGivesNoSeat() = visit {
        runOnIdle {
            cat.sendAway()
            pageShown.value = false
            assertFalse(cat.play(CatAct.TAPS), "the cat came to a card nobody sees")
        }
    }

    private fun paused(view: WidgetView): WidgetView {
        val shown = view.state as? WidgetState.Shown ?: return view
        val still = shown.elements.mapValues { (_, resolved) ->
            resolved.copy(element = resolved.element.copy(media = resolved.element.media?.copy(playing = false)))
        }
        return view.copy(state = shown.copy(elements = still))
    }

    private fun PersonUi.withRow(place: (Widget) -> Place): PersonUi =
        copy(card = card.copy(row = card.row.map { view: WidgetView -> view.copy(widget = view.widget.copy(place = place(view.widget))) }))
}
