package app.fresence.ui.room

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.ui.platform.desktopLaneWidth
import app.fresence.ui.platform.laneCount
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LANE_FRAME_MS = 16L

class CardLanesTest {
    private val keys = listOf("nika", "jonas", "maya", "theo", "ilya")
    private val collapsed = listOf(180, 80, 180, 180, 180)
    private val mayaOpen = listOf(180, 80, 330, 180, 180)

    private fun lanes(heights: List<Int>, held: Map<String, Int> = emptyMap(), keys: List<String> = this.keys, count: Int = 2) =
        packLanes(keys, heights, count, gap = 16, held).spots.map { it.lane }

    @Test
    fun cardGoesToTheShortestLane() {
        assertEquals(listOf(0, 1, 1, 0, 1), lanes(collapsed))
    }

    @Test
    fun heldLanesKeepCardsBelowAnOpenOneInPlace() {
        val held = keys.zip(lanes(collapsed)).toMap()
        assertEquals(listOf(0, 1, 1, 0, 1), lanes(mayaOpen, held))
    }

    @Test
    fun cardPushedDownByAnOpenOneMovesWithoutHeldLanes() {
        assertEquals(listOf(0, 1, 1, 0, 0), lanes(mayaOpen))
    }

    @Test
    fun newCardTakesTheShortestLaneWhileOthersAreHeld() {
        val held = keys.zip(lanes(collapsed)).toMap()
        assertEquals(listOf(0, 1, 1, 0, 1, 0), lanes(mayaOpen + 100, held, keys + "anna"))
    }

    @Test
    fun heldLaneBeyondTheLaneCountIsRepacked() {
        val held = keys.zip(lanes(collapsed, count = 3)).toMap()
        assertEquals(listOf(0, 0, 0, 0, 0), lanes(collapsed, held, count = 1))
    }

    @Test
    fun cardsSetAsideLeaveTheFirstLaneToTheOwnCardHoweverShortItIs() {
        fun aside(count: Int) =
            packLanes(listOf("own", "theo", "ilya", "maya"), listOf(80, 200, 200, 200), count, gap = 16, aside = setOf("theo", "ilya", "maya"))
        assertEquals(listOf(0, 1, 2, 1), aside(count = 3).spots.map { it.lane })
        assertEquals(listOf(0, 0, 0, 0), aside(count = 1).spots.map { it.lane })
    }

    @Test
    fun arrivalsAndDeparturesKeepTheOrder() {
        assertEquals(true, keptOrder(keys, listOf("nika", "anna", "maya", "theo", "ilya")))
    }

    @Test
    fun swappedCardsBreakTheOrder() {
        assertEquals(false, keptOrder(keys, listOf("jonas", "nika", "maya", "theo", "ilya")))
    }

    @Test
    fun lanesFollowTheWidth() {
        assertEquals(1, laneCount(width = 600, minLaneWidth = 340, gap = 16))
        assertEquals(2, laneCount(width = 696, minLaneWidth = 340, gap = 16))
        assertEquals(1, laneCount(width = 100, minLaneWidth = 340, gap = 16))
    }

    @Test
    fun lanesStopAtTheCap() {
        assertEquals(6, laneCount(width = 3440, minLaneWidth = 420, gap = 12, maxLanes = 6))
        assertEquals(7, laneCount(width = 3440, minLaneWidth = 420, gap = 12))
        assertEquals(4, laneCount(width = 1920, minLaneWidth = 420, gap = 12, maxLanes = 6))
        assertEquals(1, laneCount(width = 100, minLaneWidth = 420, gap = 12, maxLanes = 6))
    }

    @Test
    fun editorCardTakesTheLaneOfTheRoomGrid() {
        val density = Density(1f)
        assertEquals(463f, desktopLaneWidth(1920.dp, density).value)
        assertEquals(436f, desktopLaneWidth(1366.dp, density).value)
        assertEquals(408f, desktopLaneWidth(1280.dp, density).value)
        assertEquals(398f, desktopLaneWidth(840.dp, density).value)
        assertEquals(768f, desktopLaneWidth(800.dp, density).value)
        assertEquals(558f, desktopLaneWidth(3440.dp, density).value)
    }
}

@OptIn(ExperimentalTestApi::class)
class CardLanesEnterTest {
    private val items = mutableStateOf(listOf("nika", "jonas"))
    private val entering = mutableStateOf(true)
    private val greens = setOf("theo", "ilya")

    private fun ComposeUiTest.lanes(leave: (Any) -> Boolean = { false }, width: Dp = 300.dp, aside: (String) -> Boolean = { false }) {
        setContent {
            MaterialTheme {
                CardLanes(
                    items.value,
                    keyOf = { it },
                    minLaneWidth = 300.dp,
                    gap = 12.dp,
                    animateMoves = false,
                    modifier = Modifier.width(width).background(Color.White),
                    enter = { entering.value },
                    leave = leave,
                    aside = aside,
                ) { key ->
                    Box(Modifier.fillMaxWidth().height(80.dp).background(if (key in greens) Color.Green else Color.Red).testTag(key))
                }
            }
        }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(LANE_FRAME_MS)
    }

    private fun ComposeUiTest.top(key: String) = onNodeWithTag(key).fetchSemanticsNode().boundsInRoot.top

    private fun ComposeUiTest.bounds(key: String) = onNodeWithTag(key).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.pixel(key: String) = onNodeWithTag(key).captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }

    private fun ComposeUiTest.rest() = repeat(90) { mainClock.advanceTimeBy(LANE_FRAME_MS) }

    @Test
    fun theFirstCardsAreInPlaceInTheFirstFrame() = runComposeUiTest {
        lanes()
        assertEquals(0f, top("nika"))
        assertEquals(92f * density.density, top("jonas"))
    }

    @Test
    fun aNewCardStartsBelowItsPlaceAndRisesToIt() = runComposeUiTest {
        lanes()
        runOnIdle { items.value = items.value + "maya" }
        mainClock.advanceTimeBy(LANE_FRAME_MS)
        val place = 184f * density.density
        val first = top("maya")
        assertTrue(first > place, "the new card is already in its place: $first")
        mainClock.advanceTimeBy(LANE_FRAME_MS * 4)
        assertTrue(top("maya") in place..first, "the new card did not move towards its place: ${top("maya")}")
        rest()
        assertEquals(place, top("maya"), 0.5f)
        assertEquals(0f, top("nika"))
    }

    @Test
    fun aCardThatLeavesFadesInItsPlaceInsteadOfVanishingInOneFrame() = runComposeUiTest {
        lanes(leave = { true })
        rest()
        runOnIdle { items.value = listOf("jonas") }
        mainClock.advanceTimeBy(LANE_FRAME_MS * 3)
        assertTrue(top("nika") < 4f * density.density, "the leaving card moved: ${top("nika")}")
        assertTrue(top("jonas") > 0f, "the card below jumped into the freed place: ${top("jonas")}")
        rest()
        onNodeWithTag("nika").assertDoesNotExist()
        assertEquals(0f, top("jonas"), 0.5f)
    }

    @Test
    fun aCardMountedWhileThePageIsHiddenIsInPlaceAtOnce() = runComposeUiTest {
        lanes()
        runOnIdle {
            entering.value = false
            items.value = items.value + "maya"
        }
        mainClock.advanceTimeBy(LANE_FRAME_MS)
        assertEquals(184f * density.density, top("maya"), 0.5f)
        val first = pixel("maya")
        rest()
        assertEquals(first, pixel("maya"))
    }

    @Test
    fun aCardMountedWhileThePageIsShownFadesInOnTheSameFrameItMounts() = runComposeUiTest {
        lanes()
        runOnIdle { items.value = items.value + "maya" }
        mainClock.advanceTimeBy(LANE_FRAME_MS)
        val first = pixel("maya")
        rest()
        assertTrue(first != pixel("maya"), "the card mounted at its final look: $first")
    }

    @Test
    fun cardsThatWereThereBeforeDoNotMoveWhenANewOneArrives() = runComposeUiTest {
        lanes()
        runOnIdle { items.value = items.value + "maya" }
        repeat(10) {
            mainClock.advanceTimeBy(LANE_FRAME_MS)
            assertEquals(0f, top("nika"))
            assertEquals(92f * density.density, top("jonas"))
        }
    }

    @Test
    fun cardsBelowANewOneMakeRoomOnASpringInsteadOfJumping() = runComposeUiTest {
        lanes()
        val home = top("jonas")
        runOnIdle { items.value = listOf("anna") + items.value }
        val tops = mutableListOf<Float>()
        repeat(40) {
            mainClock.advanceTimeBy(LANE_FRAME_MS)
            tops += top("jonas")
        }
        val place = 184f * density.density
        assertTrue(tops.first() < place && tops.first() >= home, "the card below jumped to ${tops.first()}")
        assertTrue(tops.zipWithNext().all { (a, b) -> b >= a }, "the card below went back: $tops")
        assertEquals(place, tops.last(), 0.5f)
    }

    @Test
    fun theFirstFriendTakesTheSamplesLaneWithoutMovingTheOwnCardOrShowingThroughThem() = runComposeUiTest {
        items.value = listOf("own", "theo", "ilya")
        lanes(leave = { it in greens }, width = 612.dp, aside = { it in greens })
        rest()
        val own = bounds("own")
        val place = bounds("theo")
        runOnIdle { items.value = listOf("own", "friend") }
        repeat(60) { frame ->
            mainClock.advanceTimeBy(LANE_FRAME_MS)
            assertEquals(own, bounds("own"), "the own card moved in frame $frame")
            assertEquals(place.left to place.right, bounds("friend").let { it.left to it.right }, "the friend's card left the sample's lane in frame $frame")
            val leaves = onAllNodesWithTag("theo").fetchSemanticsNodes().isNotEmpty()
            if (leaves) {
                val under = pixel("theo")
                val both = minOf(1f - under.green, 1f - under.red)
                assertTrue(both < 0.2f, "the two cards show through each other in frame $frame: $under")
            }
        }
        assertEquals(place, bounds("friend"))
    }

    @Test
    fun atScaleZeroANewCardIsInPlaceInOneFrame() = runComposeUiTest(effectContext = NoMotion) {
        lanes()
        runOnIdle { items.value = items.value + "maya" }
        mainClock.advanceTimeBy(LANE_FRAME_MS * 2)
        assertEquals(184f * density.density, top("maya"), 0.5f)
    }
}
