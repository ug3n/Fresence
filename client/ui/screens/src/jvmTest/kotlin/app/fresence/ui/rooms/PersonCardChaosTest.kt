@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.rooms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.scene.LocalTileActs
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.deleteOwnPosts
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.HoldMenu
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.RestCheck
import app.fresence.uikit.captureToImage
import app.fresence.uikit.chaos
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.random.nextInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val ChaosStart = Instant.parse("2026-11-08T12:00:00Z")
private const val CARD_NAME = "Nika"
private const val CARD_DETAIL = "Back at six"
private const val CARD_SEED = 20261119
private const val CARD_INPUTS = 150
private const val CARD_SLOW_FACTOR = 2
private const val CARD_MAX_PAUSE_FRAMES = 30
private const val CARD_SETTLE_ONE_IN = 3
private const val CARD_INPUT_KINDS = 6
private const val LAST_NAME_TAP = 1
private const val LAST_CHEVRON_TAP = 3
private const val HOLD = 4
private const val CARD_PASS_PX = 0.5f
private const val CARD_REST_PX = 0.5f
private const val HOLD_FRAMES = 40
private const val DRAG_SLOPS = 3
private const val WARM_MS = 1500L
private const val TWO_CARDS = 2
private const val WARM_FRAMES = 94
private const val STILL_FRAMES = 6
private const val CLOSING_FRAMES = 20
private const val PHONE_TAP_FRAMES = 5
private val FLING_VIEWPORT = 120.dp
private const val FLING_MS = 80L
private const val FLING_FRAMES = 3
private val DRAG_VIEWPORT = 240.dp
private const val DRAG_STEP_PX = 30f
private const val DRAG_STEP_MS = 20L
private const val TRY_ON_SEED = 20261223
private const val TRY_ON_TOUCHES = 120
private const val TRY_ON_WAIT_FRAMES = 45
private const val TRY_ON_REACH = 0.9f
private const val TRY_ON_PASS_PX = 1f
private const val TRY_ON_MIN_MOVED = 20
private const val TRY_ON_MOVED = "moved to another set"
private const val TILE_SEED = 20261222
private const val TILE_INPUTS = 100
private const val PILL_FRAMES = 12
private const val TILE_REACH_PX = 160f
private const val MOST_FAST_TAPS = 4
private val SCROLL_ROOM = 600.dp

@OptIn(ExperimentalTestApi::class)
class PersonCardChaosTest {
    private fun runBare(testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) = runComposeUiTest(testTimeout = testTimeout) { block() }

    @Test
    fun tapsAtRandomFramesOfTheCardOpenAndCloseLeaveItOpenOrClosedMatchingTheLastTapAndHoldsAndDragsToggleNothing() {
        val inputs = twitchyTouches(CARD_INPUTS)
        runBare(testTimeout = twitchyTimeout(inputs * CARD_SLOW_FACTOR)) { stormCard(inputs) }
    }

    @Test
    fun aStillFingerOnTheChevronOfAClosingCardOpensItAgainThoughTheChevronMovesAwayFromIt() = runBare(testTimeout = twitchyTimeout(CLOSING_FRAMES)) {
        host(cards = TWO_CARDS)
        val chevron = onAllNodesWithContentDescription("Details").onFirst()
        val cardId = checkNotNull(chevron.fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("card $cardId") { it.id == cardId })
        fun height() = card.fetchSemanticsNode().size.height
        val closed = height()
        val lost = mutableListOf<String>()
        fun rest() = restUntilStill(::height)
        chevron.performTouchInput { click() }
        rest()
        val open = height()
        assertTrue(open > closed, "the chevron does not open the card: $closed to $open")
        for (frames in 1..CLOSING_FRAMES) {
            for (held in listOf(0, PHONE_TAP_FRAMES)) {
                chevron.performTouchInput { click() }
                repeat(frames) { frame() }
                val at = height()
                val spot = chevron.fetchSemanticsNode().boundsInRoot.center
                if (held == 0) {
                    onRoot().performTouchInput { click(spot) }
                } else {
                    onRoot().performTouchInput { down(spot) }
                    repeat(held) { frame() }
                    onRoot().performTouchInput { up() }
                }
                rest()
                if (height() != open) {
                    lost += "$frames frames into the close at $at tall, held $held frames: rests ${height()}"
                    chevron.performTouchInput { click() }
                    rest()
                }
            }
        }
        assertEquals(emptyList(), lost, "a still finger on the chevron of a closing card does not open it again")
    }

    @Test
    fun aTapThatStopsAFlingOfTheListTogglesNoCard() = runBare {
        val scroll = ScrollState(0)
        host(Modifier.height(FLING_VIEWPORT), scroll)
        val heights = { onAllNodesWithContentDescription("Details").fetchSemanticsNodes().map { checkNotNull(it.parent).size.height } }
        val before = heights()
        onRoot().performTouchInput { swipeUp(startY = bottom - 1f, endY = top + 1f, durationMillis = FLING_MS) }
        repeat(FLING_FRAMES) { frame() }
        assertTrue(scroll.isScrollInProgress, "the list is not flinging at the tap: ${scroll.value} of ${scroll.maxValue}")
        onRoot().performTouchInput { click(center) }
        rest()
        assertEquals(before, heights(), "a tap that stopped the fling toggled a card")
    }

    @Test
    fun aSecondFingerTappingACardWhileTheFirstDragsTheListTogglesNoCard() = runBare {
        val scroll = ScrollState(0)
        host(Modifier.height(DRAG_VIEWPORT), scroll)
        val heights = { onAllNodesWithContentDescription("Details").fetchSemanticsNodes().map { checkNotNull(it.parent).size.height } }
        val before = heights()
        onRoot().performTouchInput {
            down(0, Offset(centerX, bottom - 2f))
            moveBy(0, Offset(0f, -DRAG_STEP_PX), delayMillis = DRAG_STEP_MS)
            moveBy(0, Offset(0f, -DRAG_STEP_PX), delayMillis = DRAG_STEP_MS)
        }
        frame()
        assertTrue(scroll.value > 0, "the first finger did not drag the list")
        val name = onAllNodesWithText(CARD_NAME).onFirst().fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput {
            down(1, name)
            moveBy(0, Offset(0f, -1f), delayMillis = DRAG_STEP_MS)
            up(1)
            moveBy(0, Offset(0f, -1f), delayMillis = DRAG_STEP_MS)
            up(0)
        }
        rest()
        assertEquals(before, heights(), "a second finger tapping during a drag toggled a card")
    }

    @Test
    fun fastTapsHoldsAndScrollsOnAnOwnTileRunOneActACompletedTapAndLeaveTheTileAtRest() {
        val inputs = twitchyTouches(TILE_INPUTS)
        runBare(testTimeout = twitchyTimeout(inputs)) { stormTile(inputs) }
    }

    private fun ComposeUiTest.stormTile(inputs: Int) {
        val tiles = FakeTiles(placedTile("cup"))
        val menu = HoldMenu()
        val scroll = ScrollState(0)
        hostOwnTile(tiles, menu, scroll)
        val tile = onNode(hasContentDescription("Cup") and hasClickAction(), useUnmergedTree = true)
        fun bounds() = tile.fetchSemanticsNode().boundsInRoot
        fun pixels(): List<Color> {
            val shot = onRoot().captureToImage().toPixelMap()
            val box = bounds().roundToIntRect()
            return (box.top until box.bottom).flatMap { y -> (box.left until box.right).map { x -> shot[x, y] } }
        }
        val home = bounds()
        val still = pixels()
        val pill = onNodeWithContentDescription("Undo: cup")
        fun cardOpen() = onAllNodesWithContentDescription("More", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        val kinds = listOf("fast taps", "hold", "scroll from the tile", "hurried touch", "tap on the undo")
        chaos(TILE_SEED, inputs, kinds) {
            val before = tiles.ran.size
            val kind = kinds.random(random)
            played(kind)
            note("$kind after $before acts")
            var completed: IntRange = 0..0
            when (kind) {
                "fast taps" -> {
                    val taps = random.nextInt(1..MOST_FAST_TAPS)
                    repeat(taps) { tile.performTouchInput { click() } }
                    completed = taps..taps
                }
                "hold" -> {
                    tile.performTouchInput { down(center) }
                    repeat(HOLD_FRAMES) { frame() }
                    tile.performTouchInput { up() }
                }
                "scroll from the tile" -> {
                    tile.performTouchInput { down(center) }
                    repeat(DRAG_SLOPS) {
                        tile.performTouchInput { moveBy(Offset(0f, -viewConfiguration.touchSlop * 2), delayMillis = DRAG_STEP_MS) }
                        frame()
                    }
                    assertTrue(scroll.value > 0, "${what()}: the drag did not scroll")
                    tile.performTouchInput { up() }
                }
                "tap on the undo" -> {
                    if (onAllNodesWithContentDescription("Undo: cup").fetchSemanticsNodes().isEmpty()) {
                        tile.performTouchInput { click() }
                        completed = 1..1
                        repeat(PILL_FRAMES) { frame() }
                    }
                    val open = cardOpen()
                    val undone = tiles.undone.size
                    pill.performTouchInput { click() }
                    repeat(2) { frame() }
                    assertTrue(tiles.undone.size - undone in 0..1, "${what()}: one tap ran ${tiles.undone.size - undone} undos")
                    assertEquals(open, cardOpen(), "${what()}: a tap on the undo toggled the card")
                }
                else -> completed = if (twitch(onRoot(), TILE_REACH_PX, origin = bounds()).tapped) 1..1 else 0..1
            }
            repeat(2) { frame() }
            val ran = tiles.ran.size - before
            assertTrue(ran in completed, "${what()}: $ran acts ran, completed taps $completed")
            menu.dismiss()
            val moved = scroll.value != 0 || scroll.isScrollInProgress
            val settled = moved || random.nextInt(CARD_SETTLE_ONE_IN) == 0
            if (settled) scrollBack(scroll)
            settled
        }
        rest()
        assertEquals(home, bounds(), "the tile did not come back to its place")
        assertTrue(still == pixels(), "the tile does not look at rest as it did before the touches")
    }

    private fun ComposeUiTest.scrollBack(scroll: ScrollState) {
        rest()
        runOnIdle { scroll.dispatchRawDelta(-scroll.value.toFloat()) }
        rest()
    }

    private fun ComposeUiTest.hostOwnTile(tiles: FakeTiles, menu: HoldMenu, scroll: ScrollState) {
        mainClock.autoAdvance = false
        val person = cupCard(me = true, back = null)
        val ticker = mutableStateOf(ChaosStart)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                val acts = remember { OwnTileActs(tiles, runner.actions, { _, _, _ -> }) }
                TileTime(
                    ticker,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(ticker),
                    LocalTileMotion provides false,
                    LocalTileActs provides acts,
                ) {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                        PersonCard(person, hold = menu, openAtStart = false)
                        Spacer(Modifier.height(SCROLL_ROOM))
                    }
                }
            }
        }
        rest()
    }

    @Test
    fun twitchyTouchesOnTheTryOnSettleOnASetBesideWhereTheyLetGoNeverPassItAndPickTheOneOnScreen() {
        val touches = twitchyTouches(TRY_ON_TOUCHES)
        runBare(testTimeout = twitchyTimeout(touches)) { stormTryOn(touches) }
    }

    private fun ComposeUiTest.stormTryOn(touches: Int) {
        val pages = tryOnPages(ChaosStart)
        val picked = mutableListOf<Int>()
        mainClock.autoAdvance = false
        setContent { TryOnHost(ChaosStart) { TryOnCard(pages) { picked += it } } }
        rest()
        val pager = onNodeWithTag(TRY_ON_TAG, useUnmergedTree = true)
        fun offset() = pager.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()
        pager.performSemanticsAction(SemanticsActions.PageRight)
        rest()
        val stride = offset()
        assertTrue(stride > 0f, "the try-on does not page")
        fun position() = offset() / stride
        val width = pager.fetchSemanticsNode().size.width.toFloat()
        val pagesAtRest = RestCheck("try-on") {
            val shown = position().roundToInt()
            "screen shows set $shown, the pick is ${picked.last()}".takeIf { picked.last() != shown }
        }
        val run = chaos(TRY_ON_SEED, touches, listOf(TRY_ON_MOVED), cancels = true) {
            val before = position().roundToInt()
            twitch(pager, width * TRY_ON_REACH)
            frame()
            val released = position()
            val from = floor(released + TRY_ON_PASS_PX / stride) - TRY_ON_PASS_PX / stride
            val to = ceil(released - TRY_ON_PASS_PX / stride) + TRY_ON_PASS_PX / stride
            fun inside() = assertTrue(position() in from..to, "${what()}, let go at $released, is now at ${position()}, past the sets beside it")
            wait(TRY_ON_WAIT_FRAMES) { inside() }
            val settled = random.nextInt(CARD_SETTLE_ONE_IN) == 0 && settle({ position() }, each = { inside() })
            if (settled) {
                assertEquals(position().roundToInt() * stride, offset(), TRY_ON_PASS_PX, "${what()}: rests between two sets")
                assertAtRest(listOf(pagesAtRest))
            }
            if (position().roundToInt() != before) played(TRY_ON_MOVED)
            settled
        }
        rest()
        assertEquals(position().roundToInt() * stride, offset(), TRY_ON_PASS_PX, "the try-on rests between two sets (seed ${run.seed})")
        assertEquals(position().roundToInt(), picked.last(), "the screen and the pick differ (seed ${run.seed})")
        if (run.fixed) assertTrue(run.count(TRY_ON_MOVED) >= TRY_ON_MIN_MOVED, "only ${run.count(TRY_ON_MOVED)} touches changed the set")
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.host(modifier: Modifier = Modifier.fillMaxSize(), scroll: ScrollState = ScrollState(0), cards: Int = Int.MAX_VALUE) {
        mainClock.autoAdvance = false
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.deleteOwnPosts() }
        val room = checkNotNull(roomUi(agent.model.value, Sample.friends, ChaosStart)).let { it.copy(cards = it.cards.take(cards)) }
        val ticker = mutableStateOf(ChaosStart)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    RoomCards(room, onUpdate = {}, onLeave = {}, modifier, scroll = scroll)
                }
            }
        }
        rest()
    }

    private fun ComposeUiTest.restUntilStill(height: () -> Int) {
        var still = 0
        var last = height()
        var frames = 0
        while (still < STILL_FRAMES && frames < WARM_FRAMES) {
            frame()
            val now = height()
            still = if (now == last) still + 1 else 0
            last = now
            frames++
        }
    }

    private fun ComposeUiTest.rest() {
        mainClock.advanceTimeBy(WARM_MS)
        waitForIdle()
    }

    private fun ComposeUiTest.stormCard(inputs: Int) {
        host()
        val chevron = onAllNodesWithContentDescription("Details").onFirst()
        val cardId = checkNotNull(chevron.fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("card $cardId") { it.id == cardId })
        fun height() = card.fetchSemanticsNode().size.height.toFloat()
        fun detailShown() = onAllNodesWithText(CARD_DETAIL).fetchSemanticsNodes().isNotEmpty()
        val closed = height()
        onNodeWithText(CARD_NAME).performTouchInput { click() }
        rest()
        val open = height()
        assertTrue(open > closed + CARD_REST_PX && detailShown(), "the card does not open on a tap of the name: $closed to $open")
        onNodeWithText(CARD_NAME).performTouchInput { click() }
        rest()
        assertEquals(closed, height(), CARD_REST_PX, "the card does not close on a tap of the name")
        var expected = false
        val kinds = listOf("name tap", "chevron tap", "hold past the long press", "drag across the slop", "input on a moving card")
        val run = chaos(CARD_SEED, inputs, kinds) {
            fun check(what: String) {
                val now = height()
                assertTrue(now >= closed - CARD_PASS_PX && now <= open + CARD_PASS_PX, "$what: the card is $now tall, outside closed $closed and open $open")
            }
            val before = height()
            if (abs(before - closed) > CARD_REST_PX && abs(before - open) > CARD_REST_PX) played("input on a moving card")
            when (random.nextInt(0 until CARD_INPUT_KINDS)) {
                in 0..LAST_NAME_TAP -> {
                    played("name tap")
                    onNodeWithText(CARD_NAME).performTouchInput { click() }
                    expected = !expected
                    note("name tap at $before tall")
                }
                in LAST_NAME_TAP + 1..LAST_CHEVRON_TAP -> {
                    played("chevron tap")
                    chevron.performTouchInput { click() }
                    expected = !expected
                    note("chevron tap at $before tall")
                }
                HOLD -> {
                    played("hold past the long press")
                    onNodeWithText(CARD_NAME).performTouchInput { down(center) }
                    repeat(HOLD_FRAMES) {
                        frame()
                        check(what())
                    }
                    onNodeWithText(CARD_NAME).performTouchInput { up() }
                    note("hold at $before tall")
                }
                else -> {
                    played("drag across the slop")
                    val name = onNodeWithText(CARD_NAME)
                    name.performTouchInput { down(center) }
                    frame()
                    name.performTouchInput { moveBy(Offset(0f, -viewConfiguration.touchSlop * DRAG_SLOPS)) }
                    frame()
                    check(what())
                    name.performTouchInput { up() }
                    note("drag at $before tall")
                }
            }
            pause(CARD_MAX_PAUSE_FRAMES) { check(what()) }
            note("then ${height()} tall, wants ${if (expected) "open" else "closed"}")
            val settled = random.nextInt(CARD_SETTLE_ONE_IN) == 0 &&
                settle({ height() }, { a, b -> abs(a - b) < CARD_REST_PX / 10 }, each = { check(what()) })
            if (settled) {
                val rest = height()
                assertEquals(if (expected) open else closed, rest, CARD_REST_PX, "${what()}: the last tap wants the card ${if (expected) "open" else "closed"}")
                assertEquals(expected, detailShown(), "${what()}: the detail ${if (expected) "is missing from the open card" else "stays on the closed card"}")
            }
            settled
        }
        rest()
        assertEquals(
            if (expected) open else closed,
            height(),
            CARD_REST_PX,
            "the last tap wants the card ${if (expected) "open" else "closed"} (seed ${run.seed})",
        )
    }
}
