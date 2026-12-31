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
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DEMO_START
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.theme.fallbackColorScheme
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
private const val MOST_SHADE_A_FRAME = 0.3f
private const val UNSEEN_SHADE = 0.02f
private const val LEAST_SHADE = 0.45f
private val Behind = Color.Red
private val InTheBar = 12.dp
private val BelowTheShade = 90.dp
private val Margin = 2.dp

private data class Frame(val card: Rect, val frame: Rect, val players: Map<Long, Rect>, val below: Set<Rect>)

@OptIn(ExperimentalTestApi::class)
class CaptureRiseTest : MainClockTest() {
    private var screen = DpSize(300.dp, 760.dp)
    private var geometry = CaptureGeometry(screen, 24.dp, zoom = 1f..2f, lenses = 2)
    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Rest)
    private val looking = rest.copy(stage = CaptureStage.Looking)
    private var state by mutableStateOf(rest)
    private var chosen by mutableStateOf<Long?>(null)
    private var posts by mutableStateOf(listOf(TALL, SQUARE, WIDE, OTHER_TALL))
    private val decoded = mutableStateMapOf<Any, ImageBitmap>()
    private var dark by mutableStateOf(false)
    private var paint by mutableStateOf(Color.Gray)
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
        Box(modifier.background(paint)) {
            val picture = decoded[id] ?: return@Box
            val size = Size(picture.width.toFloat(), picture.height.toFloat())
            WholePicture(whole, size, Modifier.fillMaxSize()) { placed, scale -> Image(picture, null, placed, contentScale = scale) }
        }
    }

    private fun ComposeUiTest.show(vararg cached: Long = longArrayOf(TALL, SQUARE, WIDE, OTHER_TALL)) {
        mainClock.autoAdvance = false
        cached.forEach { decoded[ShotKey(it)] = pictures.getValue(it) }
        setContent {
            MaterialTheme(fallbackColorScheme(dark)) {
                CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                    Box(Modifier.size(screen).background(Behind)) {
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

    private fun ComposeUiTest.pixel(x: Dp, y: Dp) = at(onRoot().captureToImage().toPixelMap(), x, y)

    private fun ComposeUiTest.at(image: PixelMap, x: Dp, y: Dp) = with(density) { image[x.roundToPx(), y.roundToPx()] }

    // The margin beside the card is bare backdrop, so what differs there between the bar and below it is the shade.
    private fun ComposeUiTest.shade(): Float {
        val tone = fallbackColorScheme(dark).surface
        val image = onRoot().captureToImage().toPixelMap()
        val under = at(image, Margin, InTheBar)
        val bare = at(image, Margin, BelowTheShade)
        val whole = floatArrayOf(tone.red - bare.red, tone.green - bare.green, tone.blue - bare.blue)
        val seen = floatArrayOf(under.red - bare.red, under.green - bare.green, under.blue - bare.blue)
        return whole.indices.sumOf { (whole[it] * seen[it]).toDouble() }.toFloat() / whole.fold(0f) { sum, it -> sum + it * it }
    }

    private fun ComposeUiTest.shades(count: Int = FRAMES, each: (Int) -> Unit): List<Float> = List(count) { index ->
        each(index)
        mainClock.advanceTimeByFrame()
        shade()
    }

    @Test
    fun theStatusBarIsShadedOverARisenPictureInBothThemes() = runOnMainClock {
        show()
        for ((theme, picture) in listOf(true to Color.White, false to Color.Black)) {
            dark = theme
            paint = picture
            open(SQUARE)
            assertTrue(abs(shade()) < UNSEEN_SHADE, "shaded with the card at rest, dark=$theme: ${shade()}")
            open(TALL)
            assertTrue(shade() > LEAST_SHADE, "no shade over the risen card, dark=$theme: ${shade()}")
            val icons = pixel(150.dp, 20.dp).luminance()
            // 3:1 against the system's icons, white ones in the dark theme and black ones in the light.
            assertTrue(if (theme) icons < 0.3f else icons > 0.1f, "the icons sink into the picture, dark=$theme: $icons")
        }
    }

    @Test
    fun theShadeComesAndGoesWithTheRiseWithoutAPop() = runOnMainClock {
        // A phone the card fills: it rests right under the status bar.
        screen = DpSize(390.dp, 760.dp)
        geometry = CaptureGeometry(screen, 48.dp, zoom = 1f..2f, lenses = 2)
        dark = true
        show()
        open(SQUARE)
        val up = shades { if (it == 0) chosen = TALL }
        val down = shades { if (it == 0) chosen = SQUARE }
        val again = shades { if (it == 0) chosen = TALL }
        val closed = shades { if (it == 0) state = rest }
        val opened = shades { if (it == 0) state = looking }
        assertTrue(up.last() > LEAST_SHADE && opened.last() > LEAST_SHADE, "no shade: $up $opened")
        assertTrue(abs(down.last()) < UNSEEN_SHADE && abs(closed.last()) < UNSEEN_SHADE, "the shade stays: $down $closed")
        assertTrue(up == up.sorted() && down == down.sortedDescending(), "the shade flickers: $up $down")
        (up + down + again + closed + opened).zipWithNext { from, to ->
            assertTrue(abs(to - from) <= MOST_SHADE_A_FRAME, "the shade pops from $from to $to: ${up + down + again + closed + opened}")
        }
    }
}
