package app.fresence.ui.room

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.TileTime
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Header = Color.Green
private val RingAboveTheRoom = 12.dp
private const val HEADER_TAG = "header"
private const val ROOM_TAG = "room"
private const val CARD_TAG = "card"
private val Bar = 84.dp
private val StatusBar = 28.dp
private const val MID_SLIDE_MS = 150L
private const val PULLED_PX = 8

@OptIn(ExperimentalTestApi::class)
class RoomSlideClipTest {
    private lateinit var swipe: RoomSwipe

    private fun ComposeUiTest.twoRooms(room: Modifier) {
        val rooms = listOf("a", "b")
        var selected by mutableStateOf("a")
        setContent {
            swipe = rememberRoomSwipe()
            SideEffect {
                swipe.sync(rooms, selected)
                swipe.onSelect = { selected = it }
            }
            TileTime(mutableStateOf(Instant.parse("2026-10-06T12:00:00Z"))) {
                Column(Modifier.size(360.dp, 640.dp)) {
                    Box(Modifier.fillMaxWidth().height(64.dp).testTag(HEADER_TAG).background(Header))
                    CompositionLocalProvider(LocalRoomSwipe provides swipe) {
                        RoomPager(rooms, { selected }) { _, _ -> Box(Modifier.fillMaxSize().then(room)) }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.slide() {
        mainClock.autoAdvance = false
        swipe.step(1)
        mainClock.advanceTimeBy(MID_SLIDE_MS)
        waitForIdle()
        assertTrue(swipe.offset != 0f, "the room did not move")
    }

    private fun ComposeUiTest.paintedOverTheHeader(): Int {
        val pixels = onNodeWithTag(HEADER_TAG).captureToImage().toPixelMap()
        return (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }.count { it != Header }
    }

    @Test
    fun aRoomLeavingUpDoesNotPaintOverTheHeader() = runSkikoComposeUiTest(Size(360f, 640f)) {
        twoRooms(Modifier.background(Color.Red))
        slide()

        assertEquals(0, paintedOverTheHeader(), "header pixels painted over by the sliding room")
    }

    @Test
    fun aRingAroundTheTopCardIsWholeAtRestAndStaysUnderTheHeaderInASlide() = runSkikoComposeUiTest(Size(360f, 640f)) {
        twoRooms(
            Modifier.drawBehind {
                val above = RingAboveTheRoom.toPx()
                drawRect(Color.Red, Offset(0f, -above), Size(size.width, above))
            },
        )
        assertEquals(
            with(density) {
                (360.dp.roundToPx() * RingAboveTheRoom.roundToPx())
            },
            paintedOverTheHeader(),
            "the room at rest cuts what it draws above its edge",
        )

        slide()
        assertEquals(0, paintedOverTheHeader(), "header pixels painted over by the sliding room")
    }

    private fun ComposeUiTest.roomUnderTheBar(scroll: ScrollState, cards: @Composable () -> Unit) {
        val padding = BelowBar(Bar, PaddingValues())
        setContent {
            swipe = rememberRoomSwipe()
            SideEffect {
                swipe.sync(listOf("a"), "a")
                swipe.scroll = scroll
            }
            TileTime(mutableStateOf(Instant.parse("2026-10-06T12:00:00Z"))) {
                CompositionLocalProvider(LocalRoomSwipe provides swipe) {
                    Box(Modifier.size(360.dp, 640.dp).testTag(ROOM_TAG)) {
                        Box(OverCards.fillMaxWidth().height(Bar).testTag(HEADER_TAG))
                        Box(Modifier.fillMaxSize().fadesUnderBar(swipe, Bar)) {
                            RoomPager(listOf("a"), { "a" }, bar = Bar) { _, _ ->
                                Column(Modifier.verticalScroll(scroll).landsBelowBar(padding).padding(padding)) { cards() }
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.redByRow(): List<Float> {
        val pixels = onNodeWithTag(ROOM_TAG).captureToImage().toPixelMap()
        return (0 until pixels.height).map { y -> pixels[pixels.width / 2, y].let { it.red * it.alpha } }
    }

    @Test
    fun cardsScrolledUnderTheBarFadeOutByTheTitleWithoutAStep() = runSkikoComposeUiTest(Size(360f, 640f)) {
        val scroll = ScrollState(0)
        roomUnderTheBar(scroll) { Box(Modifier.fillMaxWidth().height(2000.dp).background(Color.Red)) }
        val bar = with(density) { Bar.roundToPx() }
        val rest = redByRow()
        assertTrue(rest.take(bar).all { it == 0f } && rest.drop(bar + 1).all { it > 0.99f }, "the bar dims a room at rest")

        runOnIdle { scroll.dispatchRawDelta(500f) }
        waitForIdle()
        val rows = redByRow()
        assertTrue(rows.take(bar / 2).all { it == 0f }, "cards show through the status bar")
        assertTrue(rows.drop(bar + 24).all { it > 0.99f }, "cards below the bar are dimmed")
        val steps = rows.zipWithNext { above, below -> below - above }
        assertTrue(steps.all { it in -0.01f..0.08f }, "the fade has a step: ${steps.min()}..${steps.max()}")
    }

    @Test
    fun theRoomAboveDoesNotPopIntoTheStatusBarAsASwitchStarts() = runSkikoComposeUiTest(Size(360f, 640f)) {
        val rooms = listOf("a", "b")
        setContent {
            swipe = rememberRoomSwipe()
            SideEffect { swipe.sync(rooms, "b") }
            TileTime(mutableStateOf(Instant.parse("2026-10-06T12:00:00Z"))) {
                CompositionLocalProvider(LocalRoomSwipe provides swipe) {
                    Box(Modifier.size(360.dp, 640.dp).testTag(ROOM_TAG)) {
                        Box(Modifier.fillMaxSize().fadesUnderBar(swipe, Bar)) {
                            RoomPager(rooms, { "b" }, bar = Bar) { _, _ -> Box(Modifier.fillMaxSize().padding(top = Bar).background(Color.Red)) }
                        }
                    }
                }
            }
        }
        waitForIdle()
        runOnIdle { swipe.pressed(true) }
        val statusBar = with(density) { StatusBar.roundToPx() }
        for (pulled in 1..PULLED_PX) {
            runOnIdle { swipe.pullTo(pulled.toFloat()) }
            waitForIdle()
            assertTrue(swipe.offset > 0f, "the room did not move")
            assertTrue(redByRow().take(statusBar).all { it == 0f }, "the room above shows in the status bar at a $pulled px pull")
        }
    }

    @Test
    fun aCardFocusedUnderTheBarScrollsOutBelowIt() = runSkikoComposeUiTest(Size(360f, 640f)) {
        val scroll = ScrollState(0)
        val first = FocusRequester()
        roomUnderTheBar(scroll) {
            Box(Modifier.fillMaxWidth().height(100.dp).testTag(CARD_TAG).focusRequester(first).focusable())
            Box(Modifier.fillMaxWidth().height(2000.dp))
        }
        runOnIdle { scroll.dispatchRawDelta(60f) }
        runOnIdle { first.requestFocus() }
        waitForIdle()

        assertEquals(with(density) { Bar.toPx() }, onNodeWithTag(CARD_TAG).fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test
    fun aTapOnTheBarDoesNotReachTheCardFadedUnderIt() = runSkikoComposeUiTest(Size(360f, 640f)) {
        val scroll = ScrollState(0)
        var taps = 0
        roomUnderTheBar(scroll) { Box(Modifier.fillMaxWidth().height(2000.dp).clickable { taps++ }) }
        runOnIdle { scroll.dispatchRawDelta(500f) }
        onNodeWithTag(ROOM_TAG).performTouchInput { click(Offset(centerX, Bar.toPx() / 2)) }
        assertEquals(0, taps, "taps through the bar")
        onNodeWithTag(ROOM_TAG).performTouchInput { click(center) }
        assertEquals(1, taps, "taps on the card")
    }

    @Test
    fun theBarFadeComesAndGoesWithARoomSwitchWithoutAJump() {
        val shares = (0..1000).map { barFadeShare(scrolled = 0f, position = it / 1000f, step = 2000f, dissolve = 0f, full = 72f) }
        assertEquals(listOf(0f, 1f, 0f), listOf(shares.first(), shares[500], shares.last()))
        assertTrue(shares.zipWithNext().all { (a, b) -> abs(a - b) < 0.05f })
        assertEquals(0f, barFadeShare(scrolled = 0f, position = 0.5f, step = 2000f, dissolve = 1f, full = 72f), "rooms dissolving in place do not move")
    }
}
