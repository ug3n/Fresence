package app.fresence.ui.media.capture

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DEMO_START
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.uikit.LocalNow
import fresence.media.v1.Kind
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SETTLED_MS = 1500L
private const val FRAMES = 40
private const val LARGEST_PART_OF_TRAVEL = 0.35f
private const val PLAYER_TAG = "rise-player-"
private const val TALL = 1L
private const val SQUARE = 2L
private const val WIDE = 3L
private const val OTHER_TALL = 4L

private data class Frame(val card: Rect, val frame: Rect, val players: Map<Long, Rect>, val below: Set<Rect>)

@OptIn(ExperimentalTestApi::class)
class CaptureRiseTest : MainClockTest() {
    private val geometry = CaptureGeometry(DpSize(300.dp, 760.dp), 24.dp, zoom = 1f..2f, lenses = 2)
    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Rest)
    private val looking = rest.copy(stage = CaptureStage.Looking)
    private var state by mutableStateOf(rest)
    private var chosen by mutableStateOf<Long?>(null)
    private var posts by mutableStateOf(listOf(TALL, SQUARE, WIDE, OTHER_TALL))
    private val decoded = mutableStateMapOf<Any, ImageBitmap>()
    private val pictures = mapOf(
        TALL to ImageBitmap(90, 160),
        SQUARE to ImageBitmap(100, 100),
        WIDE to ImageBitmap(160, 90),
        OTHER_TALL to ImageBitmap(75, 100),
    )

    private fun shot(key: Long): StripItem = StripItem.Shot(
        CaptureShot(ShotKey(key), Kind.KIND_PHOTO, null, setOf(rest.room), DEMO_START, ShotPhase.Posted(MediaId("m$key".encodeUtf8()))),
    )

    @Composable
    private fun TestPicture(whole: WholeShot?, id: Any, modifier: Modifier = Modifier) {
        Box(modifier.background(Color.Gray)) {
            val picture = decoded[id] ?: return@Box
            val size = Size(picture.width.toFloat(), picture.height.toFloat())
            WholePicture(whole, size, Modifier.fillMaxSize()) { placed, scale -> Image(picture, null, placed, contentScale = scale) }
        }
    }

    private fun ComposeUiTest.show(vararg cached: Long = longArrayOf(TALL, SQUARE, WIDE, OTHER_TALL)) {
        mainClock.autoAdvance = false
        cached.forEach { decoded[ShotKey(it)] = pictures.getValue(it) }
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                    Box(Modifier.size(300.dp, 760.dp)) {
                        CaptureTiles(
                            state,
                            CaptureShotsUi(posts.map(::shot), posts.size),
                            geometry,
                            CaptureMeter(),
                            listOf(1f, 2f),
                            "Friends",
                            CaptureActions(),
                            picture = { item, modifier -> TestPicture(this, item.id, modifier) },
                            preview = { Box(it) },
                            page = CapturePage(
                                chosen = chosen?.let(::ShotKey),
                                player = { item, _, modifier -> Box(modifier.testTag("$PLAYER_TAG${item.id}")) },
                            ),
                        )
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    private fun ComposeUiTest.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    private fun ComposeUiTest.read(): Frame {
        val frame = bounds(CAPTURE_FRAME_TAG)
        val nodes = onRoot(useUnmergedTree = true).fetchSemanticsNode().all()
        val players = posts.mapNotNull { key ->
            nodes.firstOrNull { node -> node.config.any { it.value == "$PLAYER_TAG${ShotKey(key)}" } }?.let { key to it.boundsInRoot }
        }.toMap()
        return Frame(bounds(CAPTURE_CARD_TAG), frame, players, nodes.map { it.boundsInRoot }.filter { it.top > frame.bottom }.toSet())
    }

    private fun ComposeUiTest.frames(count: Int = FRAMES, each: (Int) -> Unit = {}): List<Frame> = List(count) { index ->
        each(index)
        mainClock.advanceTimeByFrame()
        read()
    }

    private fun ComposeUiTest.open(key: Long): Frame {
        chosen = key
        state = looking
        mainClock.advanceTimeBy(SETTLED_MS)
        return read()
    }

    private fun ComposeUiTest.liftFor(shape: Float) = with(density) { geometry.riseFor(shape).toPx() }

    private fun ComposeUiTest.restTop() = with(density) { geometry.card.top.toPx() }

    private fun ComposeUiTest.still(frame: Frame, grid: Boolean): Set<Rect> {
        val buttons = with(density) { PageGeometry(geometry, rooms = 0).delete.top.toPx() }
        return frame.below.filter { grid || it.top >= buttons }.toSet()
    }

    private fun ComposeUiTest.assertRisen(at: Frame, by: Float) = assertEquals(restTop() - by, at.card.top, 1f, "the card is not risen by $by: ${at.card}")

    // Only the two tops move, without a jump, and the chosen picture stays between them.
    private fun ComposeUiTest.assertOnlyTopsMove(trace: List<Frame>, travel: Float, gridStays: Boolean = true) {
        val first = trace.first()
        trace.forEach {
            assertEquals(first.card.bottom, it.card.bottom, "the card's bottom moves")
            assertEquals(first.frame.bottom, it.frame.bottom, "the frame's bottom moves")
            assertEquals(still(first, gridStays), still(it, gridStays), "something below the frame moves")
            assertEquals(first.frame.top - first.card.top, it.frame.top - it.card.top, 1f, "the card and the frame part ways")
            it.players.values.forEach { picture -> assertTrue(picture.top >= it.card.top && picture.bottom <= it.card.bottom, "$picture leaves ${it.card}") }
        }
        trace.zipWithNext { from, to ->
            assertTrue(abs(to.card.top - from.card.top) <= travel * LARGEST_PART_OF_TRAVEL, "the top jumps: ${trace.map { it.card.top }}")
        }
    }

    private fun List<Frame>.tops() = map { it.card.top }

    private fun List<Float>.assertOneWay() = assertTrue(this == sorted() || this == sortedDescending(), "the top turns back: $this")

    @Test
    fun choosingBetweenVerticalAndSquareMovesOnlyTheTops() = runOnMainClock {
        show()
        val square = open(SQUARE)
        assertRisen(square, 0f)
        val up = frames { if (it == 0) chosen = TALL }
        assertRisen(up.last(), liftFor(16f / 9f))
        val still = square.players.getValue(SQUARE)
        up.mapNotNull { it.players[SQUARE] }.forEach { assertEquals(still.bottom, it.bottom, 1f, "the square picture moves: $it") }
        val down = frames { if (it == 0) chosen = SQUARE }
        assertRisen(down.last(), 0f)
        down.mapNotNull { it.players[SQUARE] }.forEach { assertEquals(still.bottom, it.bottom, 1f, "the square picture moves: $it") }
        assertEquals(still, down.last().players[SQUARE])
        listOf(listOf(square) + up, listOf(up.last()) + down).forEach {
            assertOnlyTopsMove(it, liftFor(16f / 9f))
            it.tops().assertOneWay()
        }
    }

    @Test
    fun aWidePictureDoesNotRaiseTheCardAndQuickChoicesDoNotJump() = runOnMainClock {
        show()
        val start = open(WIDE)
        assertRisen(start, 0f)
        val trace = frames {
            when (it) {
                0 -> chosen = TALL
                3 -> chosen = SQUARE
                6 -> chosen = OTHER_TALL
            }
        }
        assertRisen(trace.last(), liftFor(4f / 3f))
        assertOnlyTopsMove(listOf(start) + trace, liftFor(4f / 3f))
    }

    @Test
    fun deletingTheChosenVerticalPostLowersTheCardWithoutAJump() = runOnMainClock {
        show()
        val start = open(TALL)
        assertRisen(start, liftFor(16f / 9f))
        val trace = frames { if (it == 0) posts = posts - TALL }
        assertRisen(trace.last(), 0f)
        assertOnlyTopsMove(trace, liftFor(16f / 9f), gridStays = false)
        (listOf(start) + trace).tops().assertOneWay()
    }

    @Test
    fun aPageClosedOrReopenedMidRiseKeepsAContinuousTop() = runOnMainClock {
        show()
        open(SQUARE)
        val trace = frames(FRAMES * 2) {
            when (it) {
                0 -> chosen = TALL
                5 -> state = rest
                9 -> state = looking
                14 -> state = rest
            }
        }
        assertRisen(trace.last(), 0f)
        trace.tops().zipWithNext { from, to -> assertTrue(abs(to - from) <= liftFor(16f / 9f) * LARGEST_PART_OF_TRAVEL, "the top jumps: ${trace.tops()}") }
    }

    @Test
    fun aPageOpenedOnAVerticalPostFliesOutRisenInOneMove() = runOnMainClock {
        show()
        chosen = TALL
        val trace = frames { if (it == 0) state = looking }
        assertRisen(trace.last(), liftFor(16f / 9f))
        trace.tops().assertOneWay()
        val halfway = trace[trace.size / 4]
        assertTrue(halfway.card.top < restTop(), "the card waits for the page before rising: ${trace.tops()}")
    }

    @Test
    fun aPictureDecodedLateRaisesTheCardFromRest() = runOnMainClock {
        show(SQUARE)
        val start = open(TALL)
        assertRisen(start, 0f)
        val trace = frames { if (it == 0) decoded[ShotKey(TALL)] = pictures.getValue(TALL) }
        assertRisen(trace.last(), liftFor(16f / 9f))
        assertOnlyTopsMove(listOf(start) + trace, liftFor(16f / 9f))
        (listOf(start) + trace).tops().assertOneWay()
    }
}
