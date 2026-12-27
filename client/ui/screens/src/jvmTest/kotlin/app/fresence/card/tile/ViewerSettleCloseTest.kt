package app.fresence.card.tile

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toRect
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.ColorMatch
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.MotionLog
import app.fresence.uikit.boundsOf
import app.fresence.uikit.captureToImage
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.pageDrawnProblem
import app.fresence.uikit.twitchyTouches
import coil3.annotation.DelicateCoilApi
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class ViewerSettleCloseTest : MediaFlickerRig() {
    @Test
    fun aPullDownStartedWhileAPhotoPageSettlesDoesNotJumpThePage() = runPhoneUiTest {
        assertNoJump(pullDuringSettle(photos().take(2)))
    }

    @Test
    fun aPullDownStartedWhileAPageSettlesBesideAClipDoesNotJumpThePage() = runPhoneUiTest {
        assertNoJump(pullDuringSettle(photos().take(1) + clips().take(1)))
    }

    @Test
    fun aSwipeBackDuringTheReopenFlightIsIgnoredAndAPullDownFliesThePhotoItOpenedOn() = runPhoneUiTest {
        assertSwipeIgnored(photos().take(2))
    }

    @Test
    fun aSwipeBackDuringTheReopenFlightIsIgnoredAndAPullDownFliesTheClipItOpenedOn() = runPhoneUiTest {
        assertSwipeIgnored(photos().take(1) + clips().take(1))
    }

    @Test
    fun theCloseButtonPressedWhileAnArrowStepAnimatesDoesNotJumpThePage() = runPhoneUiTest {
        val items = photos().take(2)
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        val shots = mutableListOf<Shot>()
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        repeat(STEP_FRAMES) {
            frame()
            shots += shot(landing = items[1], left = items[0])
        }
        onNodeWithContentDescription(CLOSE).tap()
        repeat(CLOSE_FRAMES) {
            frame()
            shots += shot(landing = items[1], left = items[0])
        }
        assertNoJump(shots)
    }

    @Test
    fun pullsDownOneToFiveFramesAfterSeededSwipesEitherWayNeverJumpOrBringBackThePageLeft() = runPhoneUiTest {
        val items = photos().take(SEEDED_PAGES)
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        val random = Random(SEED)
        var page = 0
        val ways = mutableSetOf<Boolean>()
        repeat(twitchyTouches(SEEDED_ROUNDS)) { round ->
            val later = when (page) {
                0 -> true
                items.lastIndex -> false
                else -> random.nextBoolean()
            }
            ways += later
            val to = page + if (later) 1 else -1
            val wait = random.nextInt(1, MAX_WAIT_FRAMES + 1)
            val what = "round $round: from page $page to $to, the pull $wait frames after the swipe"
            val shots = swipeThenPull(items[to], items[page], later, wait, SEEDED_CLOSE_FRAMES)
            assertNoJump(shots, what)
            assertLeftPageStaysGone(shots, exitsLeft = later, what)
            settle()
            openViewer()
            settle()
            page = to
        }
        assertTrue(ways.size == 2, "the seed swipes only one way: $ways")
    }

    @Test
    fun aCloseStartedWhileAPhotoSettlesFliesThePageSwipedInAtItsPlace() = runPhoneUiTest {
        logFlightPlaces()
        val items = photos().take(2)
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        val (shots, places) = recordingFlight { swipeThenPull(items[1], items[0], towardsLater = true, WAIT_FRAMES, CLOSE_FRAMES) }
        assertFlightDrawn(shots, places, exitsLeft = true, flies = items[1].id)
    }

    @Test
    fun aCloseStartedWhileAClipSettlesFliesTheClipSwipedInAtItsPlace() = runPhoneUiTest {
        logFlightPlaces()
        val items = photos().take(1) + clips().take(1)
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        val (shots, places) = recordingFlight { swipeThenPull(items[1], items[0], towardsLater = true, WAIT_FRAMES, CLOSE_FRAMES) }
        assertFlightDrawn(shots, places, exitsLeft = true, flies = items[1].id)
    }

    @Test
    fun anEarlierItemExpiringDuringTheCloseFlightKeepsFlyingThePageShown() = runPhoneUiTest {
        logFlightPlaces()
        val all = photos().take(3)
        val items = mutableStateOf(all)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(true) {
                        media = LocalMediaScreen.current
                        val state = elements { photo(items.value.last().photo) }
                        CardGrid(
                            MediaTiles.views(state),
                            GridKind.DETAIL,
                            items.value.last().file,
                            null,
                            series = TileSeries(items.value, emptySet()) { viewed += it.id },
                        )
                    }
                }
            }
        }
        settle()
        goFullScreen()
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        settle()
        assertTrue(media?.shown?.pager?.settledPage == 1, "the viewer did not open on ${all[1].id}: up ${viewerUp()}, shown in turn $viewed")
        val before = viewed.size
        val (shots, places) = recordingFlight {
            val shots = mutableListOf<Shot>()
            onNodeWithContentDescription(CLOSE).tap()
            repeat(CLOSE_FRAMES) { i ->
                if (i == EXPIRE_AT_FRAME) items.value = all.drop(1)
                frame()
                shots += shot(landing = all[1], left = all[2])
            }
            shots
        }
        assertTrue(all[2].id !in viewed.drop(before), "the close flew ${all[2].id} once ${all[0].id} expired; shown in turn $viewed")
        assertTrue(shots.all { it.left == null }, "the next page was drawn while the shown one flew back: ${shots.map { it.left }}")
        assertFlightDrawn(shots, places, flies = all[1].id)
    }

    @Test
    fun anArrowKeyPressedWhileTheViewerClosesDoesNotPageTheFlight() = runPhoneUiTest {
        logFlightPlaces()
        val items = photos().take(2)
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        val targets = mutableListOf<Int?>()
        val (shots, places) = recordingFlight {
            val shots = mutableListOf<Shot>()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            repeat(CLOSE_FRAMES) { i ->
                frame()
                if (i == ARROW_AT_FRAME) {
                    assertTrue(media?.flying == true, "the viewer is not closing when the arrow key is pressed")
                    onRoot().performKeyInput { pressKey(Key.DirectionRight) }
                }
                targets += media?.shown?.pager?.targetPage
                shots += shot(landing = items[0], left = items[1])
            }
            shots
        }
        assertTrue(targets.filterNotNull().all { it == 0 }, "an arrow key during the close paged the viewer: target page per frame $targets")
        assertTrue(shots.all { it.left == null }, "an arrow key during the close drew the next page: ${shots.map { it.left }}")
        assertFlightDrawn(shots, places, flies = items[0].id)
    }

    @Test
    fun swipesDuringTheOpenFlightAreIgnoredAndTheFlightFliesThePageItOpenedOn() = runPhoneUiTest {
        logFlightPlaces()
        val items = photos().take(SEEDED_PAGES)
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        viewed.clear()
        openViewer()
        repeat(OPEN_LEAD_FRAMES) { frame() }
        val (shots, places) = recordingFlight {
            val shots = mutableListOf<Shot>()
            val shootTarget = {
                val target = media?.shown?.pager?.targetPage ?: 0
                shots += shot(landing = items[target], left = items[0])
            }
            swipe(towardsLater = true)
            repeat(BETWEEN_SWIPES_FRAMES) {
                frame()
                shootTarget()
            }
            swipe(towardsLater = true)
            repeat(OPEN_FLIGHT_FRAMES) {
                frame()
                shootTarget()
            }
            shots
        }
        val order = viewed.map { id -> items.indexOfFirst { it.id == id } }
        assertTrue(order.zipWithNext().all { (a, b) -> b >= a }, "the shown page went back during two swipes: ${viewed.toList()}")
        assertFlightDrawn(shots, places, flies = items[0].id)
    }

    @Test
    fun fastSwipesBetweenAPhotoAndAClipNeverLeaveAPageBlankOrCutInAnyFrame() = runPhoneUiTest {
        val items = photos().take(1) + clips().take(1)
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        val rest = mutableMapOf<String, Rect>()
        val restOf = { item: SeriesItem -> rest[item.id] = checkNotNull(pageDrawn(onRoot().captureToImage().toPixelMap(), item)).toRect() }
        restOf(items[0])
        swipe(towardsLater = true)
        settle()
        restOf(items[1])
        val window = onRoot().fetchSemanticsNode().size.let { Rect(0f, 0f, it.width.toFloat(), it.height.toFloat()) }
        val corner = with(density) { RoundedTileRadius.toPx() }
        val problems = mutableListOf<String>()
        var shot = 0
        val shoot = {
            val map = onRoot().captureToImage().toPixelMap()
            val pager = checkNotNull(media?.shown?.pager)
            for (page in pager.layoutInfo.visiblePagesInfo) {
                val item = items.first { it.id == page.key }
                val drawn = pageDrawn(map, item)?.toRect()
                pageDrawnProblem("frame $shot ${item.id}", rest.getValue(item.id), page.offset.toFloat(), drawn, window, corner = corner)
                    ?.let { problems += it }
            }
            shot++
        }
        repeat(FAST_SWIPES) { round ->
            val sign = if (round % 2 == 0) 1f else -1f
            onRoot().performTouchInput { down(Offset(width * 0.5f, height * 0.4f)) }
            shoot()
            repeat(FAST_SWIPE_STEPS) { step ->
                onRoot().performTouchInput { moveTo(Offset(width * 0.5f + sign * FAST_SWIPE_STEP.toPx() * (step + 1), height * 0.4f)) }
                shoot()
            }
            onRoot().performTouchInput { up() }
            repeat(BETWEEN_SWIPES_FRAMES) {
                frame()
                shoot()
            }
        }
        repeat(CLOSE_FRAMES) {
            frame()
            shoot()
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun aNeighbourDoesNotPopInWhenTheOpenFlightLandsUnderAHeldFinger() = runPhoneUiTest {
        val seen = landingSwipe(flings = false)
        assertNeighbourEmergesSmoothly(seen, "held")
    }

    @Test
    fun aNeighbourDoesNotPopInWhenTheOpenFlightLandsDuringAFling() = runPhoneUiTest {
        val seen = landingSwipe(flings = true)
        assertNeighbourEmergesSmoothly(seen, "flung")
    }

    private fun ComposeUiTest.landingSwipe(flings: Boolean): List<SwipedFrame> {
        val open = mutableStateOf(true)
        openTileless(photos(), open)
        settle()
        val moving = if (flings) LANDING_FLING_FRAMES else LANDING_FRAMES
        val (_, seen) = openFlightSwiped(open, swipe = true, frames = LANDING_FRAMES, movingFrames = moving, stepDp = LANDING_STEP, flings = flings)
        assertTrue(seen.any { it.flying } && seen.any { !it.flying }, "the swipe did not span the landing: flying ${seen.map { it.flying }}")
        return seen
    }

    private fun assertNeighbourEmergesSmoothly(seen: List<SwipedFrame>, what: String) {
        val widths = seen.map { it.neighbour?.width ?: 0 }
        val lefts = seen.map { it.photo?.left }
        val flying = seen.map(SwipedFrame::flying)
        val popped = seen.indices.drop(1).filter { i ->
            val moved = lefts[i - 1]?.let { a -> lefts[i]?.let { b -> abs(b - a) } } ?: 0
            widths[i] - widths[i - 1] > moved + NEIGHBOUR_SLACK_PX
        }
        assertTrue(
            popped.isEmpty(),
            "$what: the neighbour grows faster than its page moves at frames $popped; its width per frame $widths, photo left $lefts, flying $flying",
        )
    }

    private class Shot(val time: Long, val landing: IntRect?, val left: IntRect?, val flying: Boolean = false, val subject: String? = null)

    private fun ComposeUiTest.shot(landing: SeriesItem, left: SeriesItem): Shot {
        val map = onRoot().captureToImage().toPixelMap()
        return Shot(mainClock.currentTime, pageDrawn(map, landing), pageDrawn(map, left), media?.flying == true, pagedTo())
    }

    private fun pagedTo(): String? {
        val pager = media?.shown?.pager ?: return null
        return pager.layoutInfo.visiblePagesInfo.firstOrNull { it.index == pager.targetPage }?.key as? String
    }

    private fun ComposeUiTest.assertFlightDrawn(shots: List<Shot>, places: Map<Long, Rect>, exitsLeft: Boolean? = null, flies: String? = null) {
        val flying = shots.map { it.flying }
        val drawn = shots.map { it.landing }
        drawn.forEachIndexed { i, rect -> assertTrue(rect != null, "frame $i of the flight does not draw the page it flies; per frame $drawn, flying $flying") }
        val path = places.toSortedMap().values.toList()
        val edges = listOf<Pair<String, (Rect) -> Float>>("left" to { it.left }, "top" to { it.top }, "right" to { it.right }, "bottom" to { it.bottom })
        for ((name, edge) in edges) {
            val steps = path.map(edge).zipWithNext { a, b -> abs(b - a) }
            assertNull(jumpProblem("the $name edge of the flight's place", steps), "$name edges ${path.map(edge)}")
        }
        flies?.let { id ->
            val subjects = shots.map { it.subject }
            assertTrue(subjects.all { it == id }, "the flight did not fly $id every frame: $subjects")
        }
        exitsLeft?.let { assertLeftPageStaysGone(shots, it) }
        assertDrawnAtItsPlace(shots, places)
    }

    private val places = mutableMapOf<Long, Rect>()

    private fun logFlightPlaces() {
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) {
                for (i in 0 until samples.size) {
                    samples.drawn[i]?.let { places[samples.frameNanos[i] / 1_000_000 - PLACE_FRAME_MS] = it }
                }
            }
        }
    }

    @AfterTest
    fun dropFlightLog() {
        FrameMarks.motionLog = null
    }

    private fun ComposeUiTest.recordingFlight(block: () -> List<Shot>): Pair<List<Shot>, Map<Long, Rect>> {
        places.clear()
        val shots = block()
        settle()
        return shots.dropLastWhile { !it.flying } to places.toMap()
    }

    private fun ComposeUiTest.assertDrawnAtItsPlace(shots: List<Shot>, places: Map<Long, Rect>, what: String = "") {
        val window = onRoot().fetchSemanticsNode().size
        val timeline = TreeMap(places)
        var checked = 0
        for (shot in shots) {
            val place = timeline.floorEntry(shot.time)?.takeIf { shot.time - it.key < PLACE_FRAME_MS }?.value ?: continue
            val page = shot.landing ?: continue
            if (place.top < 0 || place.bottom > window.height) continue
            checked++
            val off = "$what: at ${shot.time} ms the page is drawn at $page, the flight places it at $place"
            assertTrue(abs(page.top - place.top) <= PLACE_SLACK_PX && abs(page.bottom - place.bottom) <= PLACE_SLACK_PX, off)
            if (page.left > 0 && page.right < window.width) assertTrue(abs(page.width - place.width) <= PLACE_SLACK_PX, off)
        }
        val times = shots.map { it.time }
        assertTrue(checked >= MIN_PLACED_FRAMES, "$what: only $checked frames drew the page in flight; places at ${places.keys}, shots at $times")
    }

    private fun assertNoJump(shots: List<Shot>, what: String = "") {
        val drawn = shots.map { it.landing }
        drawn.forEachIndexed { i, rect -> assertTrue(rect != null, "$what: frame $i does not draw the page swiped in; per frame $drawn") }
        val edges = listOf<Pair<String, (IntRect) -> Int>>("left" to { it.left }, "top" to { it.top }, "right" to { it.right }, "bottom" to { it.bottom })
        for ((name, edge) in edges) {
            val path = shots.map { shot -> shot.landing?.let(edge)?.toFloat() }
            val steps = path.zipWithNext { a, b -> if (a == null || b == null) null else abs(b - a) }
            assertNull(jumpProblem("$what: the $name edge of the page swiped in", steps), "$name edges ${path.map { it?.toInt() }}")
        }
    }

    private fun assertLeftPageStaysGone(shots: List<Shot>, exitsLeft: Boolean, what: String = "") {
        val drawn = shots.map { it.landing }
        drawn.forEachIndexed { i, rect -> assertTrue(rect != null, "$what: frame $i after the swipe does not draw the page swiped in; per frame $drawn") }
        val trailing = shots.map { shot -> shot.left?.let { if (exitsLeft) -it.right else it.left } }
        val inFlight = shots.indices.filter { shots[it].flying && shots[it].left != null && shots[it].landing != null }
        assertTrue(inFlight.isEmpty(), "$what: the page swiped away is drawn beside the flying page at frames $inFlight; its trailing edge per frame $trailing")
        var gone = trailing.firstOrNull() == null
        trailing.zipWithNext().forEachIndexed { i, (a, b) ->
            assertTrue(!gone || b == null, "$what: the page swiped away came back at frame ${i + 1} after it was gone; its trailing edge per frame $trailing")
            assertTrue(
                a == null || b == null || b >= a,
                "$what: the page swiped away came back from $a to $b at frame ${i + 1}; its trailing edge per frame $trailing",
            )
            if (a != null && b == null) gone = true
        }
    }

    private fun ComposeUiTest.pullDuringSettle(items: List<SeriesItem>): List<Shot> {
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        swipe(towardsLater = true)
        settle()
        return swipeThenPull(items[0], items[1], towardsLater = false, WAIT_FRAMES, CLOSE_FRAMES)
    }

    private fun ComposeUiTest.assertSwipeIgnored(items: List<SeriesItem>) {
        openSeries(items, WidgetKind.PHOTOS)
        goFullScreen()
        swipe(towardsLater = true)
        settle()
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        openViewer()
        repeat(OPEN_FLIGHT_FRAMES) { frame() }
        assertTrue(media?.flying == true, "the reopen flight landed before the swipe")
        val shots = swipeThenPull(items[1], items[0], towardsLater = false, WAIT_FRAMES, CLOSE_FRAMES)
        val subjects = shots.map { it.subject }
        assertTrue(subjects.all { it == null || it == items[1].id }, "a swipe during the reopen flight paged the viewer: $subjects")
        assertNoJump(shots)
        assertLeftPageStaysGone(shots, exitsLeft = false)
    }

    private fun ComposeUiTest.swipeThenPull(landing: SeriesItem, left: SeriesItem, towardsLater: Boolean, wait: Int, closeFrames: Int): List<Shot> {
        val shots = mutableListOf<Shot>()
        val shoot = { shots += shot(landing, left) }
        swipe(towardsLater)
        repeat(wait) {
            frame()
            shoot()
        }
        onRoot().performTouchInput { down(center) }
        frame()
        shoot()
        repeat(DRAG_STEPS) { step ->
            onRoot().performTouchInput { moveTo(center + Offset(0f, DRAG_STEP.toPx() * (step + 1))) }
            frame()
            shoot()
        }
        onRoot().performTouchInput { up() }
        repeat(closeFrames) {
            frame()
            shoot()
        }
        return shots
    }

    private fun ComposeUiTest.swipe(towardsLater: Boolean) {
        val sign = if (towardsLater) -1f else 1f
        onRoot().performTouchInput { down(Offset(width * 0.5f, height * 0.4f)) }
        frame()
        repeat(SWIPE_STEPS) { step ->
            onRoot().performTouchInput { moveTo(Offset(width * 0.5f + sign * SWIPE_STEP.toPx() * (step + 1), height * 0.4f)) }
            frame()
        }
        onRoot().performTouchInput { up() }
    }

    private fun ComposeUiTest.pageDrawn(map: PixelMap, item: SeriesItem): IntRect? {
        val match = ColorMatch(colorsOf(item), COLOR_SLACK)
        val strip = onAllNodes(hasTestTag(VIEWER_DOTS)).fetchSemanticsNodes().firstOrNull { it.layoutInfo.isPlaced }?.boundsInRoot
            ?: return map.boundsOf(match)
        val aroundTheStrip = listOf(
            IntRect(0, 0, map.width, strip.top.toInt()),
            IntRect(0, 0, strip.left.toInt(), map.height),
            IntRect(ceil(strip.right).toInt(), 0, map.width, map.height),
            IntRect(0, ceil(strip.bottom).toInt(), map.width, map.height),
        )
        return aroundTheStrip.mapNotNull { map.boundsOf(match, it) }.reduceOrNull { a, b ->
            IntRect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
        }
    }

    private fun colorsOf(item: SeriesItem): List<Color> = when (item) {
        is SeriesItem.Shot -> listOf(PhotoColors[item.id.removePrefix("photo_").toInt()])
        is SeriesItem.Reel -> shadesOf(ClipColors[item.id.removePrefix("clip_").toInt()])
    }

    private fun shadesOf(full: Color): List<Color> = (0..BRIGHTENING_SHADES).map { lerpColor(still(full), full, it / BRIGHTENING_SHADES.toFloat()) }

    private companion object {
        const val OPEN_FLIGHT_FRAMES = 16
        const val WAIT_FRAMES = 2
        const val STEP_FRAMES = 2
        const val DRAG_STEPS = 4
        val DRAG_STEP = 40.dp
        const val SWIPE_STEPS = 4
        val SWIPE_STEP = 25.dp
        const val CLOSE_FRAMES = 30
        const val FAST_SWIPES = 6
        const val FAST_SWIPE_STEPS = 6
        val FAST_SWIPE_STEP = 40.dp
        const val LANDING_FRAMES = 30
        const val LANDING_FLING_FRAMES = 10
        val LANDING_STEP = 8.dp
        const val NEIGHBOUR_SLACK_PX = 4
        const val SEED = 20261219
        const val SEEDED_PAGES = 3
        const val SEEDED_ROUNDS = 30
        const val MAX_WAIT_FRAMES = 5
        const val EXPIRE_AT_FRAME = 3
        const val ARROW_AT_FRAME = 2
        const val OPEN_LEAD_FRAMES = 3
        const val BETWEEN_SWIPES_FRAMES = 2
        const val PLACE_FRAME_MS = 16L
        const val PLACE_SLACK_PX = 2f
        const val MIN_PLACED_FRAMES = 4
        const val SEEDED_CLOSE_FRAMES = 12
        const val BRIGHTENING_SHADES = 10
    }
}
