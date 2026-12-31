package app.fresence.ui.media.capture

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.fresence.ui.media.MAX_POSTS
import kotlin.math.abs
import kotlin.math.log2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val Finger = 48.dp
private val Slack = 0.01.dp
private val Zoom = 0.6f..5f
private val Lenses = listOf(0.6f, 1f, 2f, 5f)
private val FigureHalf = 27.5.dp

class CaptureGeometryTest {
    private fun of(width: Int, height: Int, top: Dp = 24.dp, bottom: Dp = 0.dp) = CaptureGeometry(DpSize(width.dp, height.dp), top, bottom, Zoom, lenses = 4)

    private val screens = buildList {
        for (width in 320..480 step 20) for (height in 640..1000 step 24) for (bar in listOf(0, 24, 48)) add(Triple(width, height, bar))
        for (width in 640..960 step 40) for (height in 360..480 step 24) add(Triple(width, height, 0))
        add(Triple(800, 1280, 24))
        add(Triple(1280, 800, 24))
    }

    private fun everyScreen(check: CaptureGeometry.(screen: DpSize) -> Unit) {
        for ((width, height, bar) in screens) {
            val screen = DpSize(width.dp, height.dp)
            try {
                of(width, height, bottom = bar.dp).check(screen)
            } catch (e: AssertionError) {
                throw AssertionError("$width x $height, bottom bar $bar: ${e.message}", e)
            }
        }
    }

    private fun assertNear(expected: DpRect, actual: DpRect, what: String) {
        val off = listOf(expected.left - actual.left, expected.top - actual.top, expected.right - actual.right, expected.bottom - actual.bottom)
        assertTrue(off.all { abs(it.value) <= 1f }, "$what: expected $expected, was $actual")
    }

    private fun at(x: Int, y: Int, width: Int, height: Int) = DpRect(x.dp, y.dp, (x + width).dp, (y + height).dp)

    private infix fun DpRect.overlaps(other: DpRect) =
        left + Slack < other.right && other.left + Slack < right && top + Slack < other.bottom && other.top + Slack < bottom

    private infix fun DpRect.within(outer: DpRect) =
        left >= outer.left - Slack && top >= outer.top - Slack && right <= outer.right + Slack && bottom <= outer.bottom + Slack

    @Test
    fun aUsualPhoneGetsThePickedLook() {
        val g = of(390, 844)
        assertNear(at(8, 100, 374, 728), g.card, "card")
        assertNear(at(20, 112, 350, 350), g.frame, "frame")
        assertNear(at(20, 470, 111, 109), g.sent, "sent")
        assertNear(at(20, 585, 111, 46), g.undo, "undo")
        assertNear(at(20, 639, 111, 57), g.flash, "flash")
        assertNear(at(139, 470, 112, 226), g.lensColumn, "lenses")
        assertNear(at(259, 470, 111, 226), g.mode, "mode")
        assertNear(at(20, 704, 111, 112), g.left, "left")
        assertNear(at(139, 704, 112, 112), g.shutter, "shutter")
        assertNear(at(259, 704, 111, 112), g.right, "right")
        assertNear(at(20, 470, 350, 109), g.strip, "strip")
        assertEquals(57f, (g.lensCenter(0) - g.lensCenter(1)).value, 0.1f)
        assertEquals(56.6f, g.zoomDoubling.value, 0.1f)
    }

    @Test
    fun everythingStaysOnTheScreen() = everyScreen { screen ->
        assertTrue(card within DpRect(0.dp, 24.dp, screen.width, screen.height), "card $card")
        val tiles = listOf(frame, sent, undo, flash, lensColumn, mode, left, shutter, right, strip, roomsArea)
        tiles.forEach { assertTrue(it within card, "$it leaves the card $card") }
    }

    @Test
    fun tilesDoNotOverlap() = everyScreen {
        assertApart(listOf(frame, sent, undo, flash, lensColumn, mode, left, shutter, right))
    }

    private fun assertApart(tiles: List<DpRect>) =
        tiles.forEachIndexed { i, one -> tiles.drop(i + 1).forEach { assertTrue(!(one overlaps it), "$one overlaps $it") } }

    @Test
    fun aFingerHitsEveryTile() = everyScreen {
        val touched = listOf(sent, undo, flash, lensColumn, mode, left, shutter, right)
        touched.forEach { assertTrue(it.width >= Finger - Slack && it.height >= Finger - Slack, "$it is under 48 dp") }
        assertTrue(lensCenter(0) - lensCenter(1) >= Finger - Slack, "lenses ${lensCenter(0) - lensCenter(1)} apart")
    }

    @Test
    fun theFingerEndsBelowTheFigureAtFullZoom() = everyScreen {
        val pull = ZoomSlop + zoomDoubling * log2(Zoom.endInclusive / Zoom.start)
        val finger = (shutter.top + shutter.bottom) / 2 - pull
        assertEquals((lensColumn.top - 8.dp + 85.dp).value, finger.value, 0.1f)
        assertTrue(finger >= lensCenter(Lenses.lastIndex) + FigureHalf, "the finger at $finger covers the figure")
    }

    @Test
    fun theFrameIsSquareAndStaysAsLargeAsTheScreenAllows() {
        everyScreen { assertEquals(frame.width.value, frame.height.value, 0.01f) }
        assertEquals(350f, of(390, 844).frame.width.value, 0.1f)
        assertEquals(372f, of(412, 915).frame.width.value, 0.1f)
        assertTrue(of(360, 640).frame.width >= 256.dp, "frame ${of(360, 640).frame.width}")
    }

    @Test
    fun theZoomFigureStaysInItsTileUpToTheCameraMaximum() {
        val g = CaptureGeometry(DpSize(390.dp, 844.dp), 24.dp, zoom = 0.6f..20f, lenses = Lenses.size)
        for (zoom in listOf(0.6f, 1f, 3f, 5f, 12f, 20f, 25f)) {
            val y = g.lensPlace(Lenses, zoom)
            val inside = y - FigureHalf >= g.lensColumn.top - Slack && y + FigureHalf <= g.lensColumn.bottom + Slack
            assertTrue(inside, "at $zoom the figure is at $y of ${g.lensColumn}")
        }
    }

    @Test
    fun theCameraMaximumIsTheLastStopOfTheColumn() {
        val g = CaptureGeometry(DpSize(390.dp, 844.dp), 24.dp, zoom = 0.6f..20f, lenses = Lenses.size)
        assertEquals(Lenses + 20f, g.lensStops(Lenses))
        assertEquals(g.lensCenter(4, stops = 5).value, g.lensPlace(Lenses, 20f).value, 0.1f)
        assertEquals(g.lensCenter(3, stops = 5).value, g.lensPlace(Lenses, 5f).value, 0.1f)
        assertEquals(Lenses, of(390, 844).lensStops(Lenses))
    }

    @Test
    fun aShortZoomRangeKeepsItsFullStep() {
        assertEquals(64.dp, CaptureGeometry(DpSize(390.dp, 844.dp), 24.dp, zoom = 1f..2f, lenses = 2).zoomDoubling)
    }

    @Test
    fun aLongZoomRangeShortensItsStepInsteadOfReachingTheFrame() {
        val g = CaptureGeometry(DpSize(360.dp, 640.dp), 24.dp, zoom = 0.5f..10f, lenses = 4)
        val pull = ZoomSlop + g.zoomDoubling * log2(20f)
        assertTrue(g.zoomDoubling < 64.dp)
        assertTrue(pull <= (g.shutter.top + g.shutter.bottom) / 2 - g.frame.bottom - 85.dp + Slack)
    }

    @Test
    fun aPlaceInTheColumnGivesBackTheZoomThatStandsThere() {
        val g = of(390, 844)
        for (zoom in listOf(0.6f, 0.8f, 1f, 1.5f, 2f, 3.3f, 5f)) assertEquals(zoom, g.lensZoom(Lenses, g.lensPlace(Lenses, zoom)), 0.01f)
        assertEquals(0.6f, g.lensZoom(Lenses, g.lensColumn.bottom + 200.dp), "below the column")
        assertEquals(5f, g.lensZoom(Lenses, g.lensColumn.top - 200.dp), "above the column")
    }

    private fun everyPage(check: PageGeometry.(camera: CaptureGeometry, rooms: Int) -> Unit) = everyScreen {
        for (rooms in 0..6) PageGeometry(this, rooms).check(this, rooms)
    }

    private fun PageGeometry.tiles(rooms: Int) =
        List(MAX_POSTS, ::postCell) + listOf(delete, shutter, share) + if (rooms in 2..3) List(rooms, ::room) else emptyList()

    @Test
    fun thePageKeepsTheCardThePictureAndTheBottomRowOfTheCamera() = everyPage { camera, _ ->
        assertEquals(camera.card, card)
        assertEquals(camera.frame, frame)
        assertEquals(listOf(camera.left, camera.shutter, camera.right), listOf(delete, shutter, share))
    }

    @Test
    fun allTenPostsAreSeenBetweenThePictureAndTheButtons() = everyPage { _, rooms ->
        val below = if (rooms > 1) roomRow else delete
        List(MAX_POSTS, ::postCell).forEach {
            assertTrue(it within posts, "$it leaves the space of the posts $posts")
            assertTrue(it.top >= frame.bottom - Slack || it.left >= frame.right - Slack, "$it covers the picture $frame")
            assertTrue(it.bottom <= below.top + Slack, "$it runs into $below")
        }
    }

    @Test
    fun postsStandFiveAcrossOverTheRoomsAndFourWithOneRoom() {
        val several = PageGeometry(of(390, 844), rooms = 3)
        assertEquals(several.postCell(0).top, several.postCell(4).top)
        assertEquals(several.postCell(0).left, several.postCell(5).left)
        assertNear(at(20, 648, 350, 48), several.roomRow, "rooms")
        val alone = PageGeometry(of(390, 844), rooms = 1)
        assertEquals(alone.postCell(0).left, alone.postCell(4).left)
        assertNear(at(43, 470, 70, 70), alone.postCell(0), "first post")
        assertNear(at(20, 470, 350, 226), alone.posts, "posts of one room")
    }

    @Test
    fun theFilmStartsEarlierInItsRowWhenThereIsNoRoomToTheRight() {
        val page = PageGeometry(of(390, 844), rooms = 3)
        assertEquals(listOf(0, 2, 2, 2), List(4) { page.besideFilm(it, film = 0) })
        assertEquals(listOf(0, 0, 3, 3, -2, 2), List(6) { page.besideFilm(it, film = 4) })
        assertEquals(page.postCell(2).left, page.filmCell(4).left)
        assertEquals(page.postCell(4).right, page.filmCell(4).right)
    }

    @Test
    fun theOtherPostsMoveRoundTheFilmAndStayBetweenThePictureAndTheButtons() = everyPage { _, _ ->
        if (!filmFits(MAX_POSTS)) return@everyPage
        for (film in 0 until MAX_POSTS) {
            val others = (0 until MAX_POSTS).filter { it != film }.map { postCell(it + besideFilm(it, film)) }
            assertApart(others + filmCell(film))
            (others + filmCell(film)).forEach { assertTrue(it within posts, "$it of the film at $film leaves $posts") }
        }
    }

    @Test
    fun aShortWindowWithRoomsHasSpareCellsForTheFilmOnlyUpToEightPosts() {
        val short = PageGeometry(of(360, 640), rooms = 3)
        assertTrue(short.filmFits(8))
        assertTrue(!short.filmFits(9))
        for (film in 0 until MAX_POSTS) assertTrue(short.filmCell(film) within short.posts)
        assertTrue(PageGeometry(of(360, 640), rooms = 1).filmFits(MAX_POSTS))
    }

    @Test
    fun thePageHasNoOverlapAndAFingerHitsItsTiles() = everyPage { _, rooms ->
        assertApart(tiles(rooms) + frame)
        tiles(rooms).forEach { assertTrue(it.width >= Finger - Slack && it.height >= Finger - Slack, "$it is under 48 dp") }
    }
}
