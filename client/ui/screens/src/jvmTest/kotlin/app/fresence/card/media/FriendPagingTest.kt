package app.fresence.card.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.grid.rememberTileOpenState
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.DrawnRims
import app.fresence.card.tile.FakeClipDecoder
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.OwnPostActions
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.PhoneWindow
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.Revealing
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TilePhase
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.elements
import app.fresence.card.tile.photoOf
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.reel
import app.fresence.card.tile.shot
import app.fresence.card.tile.tile
import app.fresence.card.tile.views
import app.fresence.media.ViewerPhase
import app.fresence.ui.app.TileTime
import app.fresence.uikit.Chaos
import app.fresence.uikit.RestCheck
import app.fresence.uikit.captureToImage
import app.fresence.uikit.chaos
import app.fresence.uikit.handoverOrderProblem
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class FriendPagingTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")

    private inner class Friend(val name: String, count: Int) {
        val posts = mutableStateListOf(*Array<SeriesItem>(count) { shot("${name}_$it", 30 - it, start) })
        var open by mutableStateOf<String?>(null)
        var tileOpens = true
        var inTile = 0
        var avatar = Color.Gray
        var photo = Color.Gray
        var own: OwnPostActions? = null
    }

    private val ann = Friend("Ann", 2)
    private val bob = Friend("Bob", 1)
    private val cid = Friend("Cid", 3)
    private val dan = Friend("Dan", 1)
    private lateinit var screen: MediaScreen

    @Test
    fun aSwipePastTheLastPostOpensTheNextFriendAndClosesThePreviousOne() = phone {
        swipes(-1)
        assertEquals("Ann_1", shownPost())
        swipes(-1)
        assertEquals("Bob_0", shownPost())
        assertEquals(listOf(null, "Bob_0", null), listOf(ann.open, bob.open, cid.open))
        assertEquals("Bob", headerName())
    }

    @Test
    fun thePageUnderTheViewerIsDrawnOnlyWhileItShows() = phone {
        assertTrue(screen.covers, "the page is drawn under an opaque viewer")
        swipes(-1)
        assertTrue(screen.covers)
        onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, PULL_PX))
        }
        frames(1)
        assertFalse(screen.covers, "the page is missing behind a pulled post")
        onRoot().performTouchInput {
            repeat(PULL_STEPS) { moveBy(Offset(0f, PULL_PX)) }
            up()
        }
        frames(FRAMES)
        assertNull(screen.shown)
        assertEquals(PageCorner.toArgb(), onRoot().captureToImage().toPixelMap().let { it[1, it.height - 2] }.toArgb())
    }

    @Test
    fun aFriendOpensOnTheirFirstPostAndOneWithNothingNewIsNotSkipped() = phone(from = bob) {
        swipes(-1)
        assertEquals("Cid_0", shownPost(), "the posts go in order, seen or not")
        repeat(3) { swipes(-1) }
        assertEquals("Dan_0", shownPost(), "Dan has only seen posts")
    }

    @Test
    fun theRoomGoesRoundFromItsLastPostToItsFirstAndBack() = phone(from = dan) {
        swipes(-1)
        assertEquals("Ann_0", shownPost())
        assertEquals("Ann", headerName())
        swipes(1)
        assertEquals("Dan_0", shownPost())
        turnsFriend(1)
        frames(FRAMES)
        assertEquals("Ann_0", shownPost())
        turnsFriend(-1)
        frames(FRAMES)
        assertEquals("Dan_0", shownPost())
    }

    @Test
    fun thePillsAtBothEndsOfTheRowTurnToTheFriendsRoundTheRoom() = phone {
        tapsPill(VIEWER_PREVIOUS_FRIEND)
        assertEquals("Dan_0", shownPost(), "the pill before the first friend does not lead to the last one")
        tapsPill(VIEWER_NEXT_FRIEND)
        assertEquals("Ann_0", shownPost())
        swipes(-1)
        assertEquals("Ann_1", shownPost())
        tapsPill(VIEWER_NEXT_FRIEND)
        assertEquals("Bob_0", shownPost())
        tapsPill(VIEWER_PREVIOUS_FRIEND)
        assertEquals("Ann_1", shownPost(), "the pill does not lead where a swipe back does")
    }

    @Test
    fun theNextFriendsButtonDoesNotGrowOnTheLastPost() = phone {
        swipes(-1)
        assertEquals("Ann_1", shownPost())
        val (previous, next) = listOf(VIEWER_PREVIOUS_FRIEND, VIEWER_NEXT_FRIEND).map { tag ->
            onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.boundsInRoot }.single { it.width > 0f }
        }
        assertEquals(previous.width, next.width, 1f)
    }

    @Test
    fun aViewerOfOneFriendHasNoPills() = phone(friends = false) {
        listOf(VIEWER_PREVIOUS_FRIEND, VIEWER_NEXT_FRIEND).forEach { onNodeWithTag(it).assertDoesNotExist() }
    }

    @Test
    fun aRoomOfTwoShowsTheOtherFriendOnBothSides() = phone(room = listOf(ann, bob)) {
        turnsFriend(-1)
        frames(FRAMES)
        assertEquals("Bob_0", shownPost())
        turnsFriend(1)
        frames(FRAMES)
        assertEquals("Ann_0", shownPost())
    }

    @Test
    fun aPostThatExpiresAcrossTheSeamLeavesTheShownOneInPlace() = phone(from = dan) {
        swipes(-1)
        ann.posts.removeAt(1)
        frames(FRAMES)
        assertEquals("Ann_0", shownPost())
        swipes(1)
        assertEquals("Dan_0", shownPost())
    }

    @Test
    fun aRoomTallerThanTheScreenIsSwipedFromItsFirstFriendToItsLastAndBack() {
        val room = List(ROOM_OF_MANY) { Friend("Friend$it", count = 1) }
        phone(from = room.first(), room = room) {
            val there = room.drop(1).map {
                swipes(-1)
                shownFriend()?.name
            }
            assertEquals(room.drop(1).map { it.name }, there)
            val back = room.dropLast(1).map {
                swipes(1)
                shownFriend()?.name
            }
            assertEquals(room.dropLast(1).reversed().map { it.name }, back)
        }
    }

    @Test
    fun aViewerOpenedInTheMiddleOfTheRoomGoesBothWays() = phone(from = cid) {
        swipes(1)
        assertEquals("Bob_0", shownPost())
        repeat(4) { swipes(-1) }
        assertEquals("Dan_0", shownPost())
    }

    @Test
    fun aFriendWhoseCardComesAfterTheOpeningIsStillOnTheWay() = phone(from = bob, late = cid) {
        joinsLate()
        swipes(-1)
        assertEquals("Cid_0", shownPost())
    }

    @Test
    fun thePhotoOfAFriendBelowTheScreenGoesDownOnClose() {
        val room = List(ROOM_OF_MANY) { Friend("Friend$it", count = 1) }
        paints(room.last(), avatar = Color.Green, photo = Color.Red)
        phone(from = room.first(), room = room) {
            repeat(ROOM_OF_MANY - 1) { swipes(-1) }
            onAllNodes(hasTestTag(VIEWER_CLOSE) and isEnabled()).onFirst().performClick()
            var red = 0f
            repeat(FRAMES) {
                frames(1)
                val pixels = onRoot().captureToImage().toPixelMap()
                red = maxOf(red, pixels[pixels.width / 2, pixels.height * 17 / 20].red)
            }
            assertTrue(red > PASSING_PHOTO_RED, "the photo does not pass the bottom of the screen: $red")
            assertTrue(screen.opened.none { it.phase.showing })
        }
    }

    @Test
    fun aScreenReaderTurnsToTheNextFriendAndBack() = phone {
        turnsFriend(1)
        frames(FRAMES)
        assertEquals("Bob_0", shownPost())
        assertEquals("Bob", headerName())
        turnsFriend(-1)
        frames(FRAMES)
        assertEquals("Ann", headerName(), "the screen reader did not go back")
    }

    @Test
    fun theChromeIsComposedPieceByPieceBeforeTheOpeningFlightShowsIt() = phone {
        closes()
        frames(FRAMES)
        ann.open = "Ann_0"
        val arrivals = mutableMapOf<String, Int>()
        var flights = 0
        repeat(FRAMES) {
            frames(1)
            val flight = screen.shown?.flight ?: return@repeat
            flights++
            listOf(VIEWER_HEADER, VIEWER_PANEL)
                .filter { onAllNodesWithTag(it, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                .forEach { arrivals.getOrPut(it) { flights } }
            if (flight.p > CHROME_SHOWS) assertEquals(2, arrivals.size, "the chrome shows at ${flight.p} without all of its parts")
        }
        assertTrue(arrivals.getValue(VIEWER_HEADER) > 1, "the header is composed in the frame that starts the flight")
        assertTrue(arrivals.getValue(VIEWER_PANEL) > arrivals.getValue(VIEWER_HEADER), "the panel shares a frame with the header")
    }

    @Test
    fun twoFriendsOnTheWayShareOneHeader() = phone(from = bob) {
        onRoot().performTouchInput {
            down(center)
            repeat(DRAG_STEPS) { moveBy(Offset(-width * 0.04f, 0f), delayMillis = 16) }
        }
        frames(4)
        assertNotNull(screen.betweenFriends)
        val drawn = onAllNodesWithTag(VIEWER_HEADER).fetchSemanticsNodes().count { it.layoutInfo.isPlaced }
        assertEquals(1, drawn, "two headers are drawn over each other")
        onRoot().performTouchInput { up() }
        frames(FRAMES)
    }

    @Test
    fun aTurnToAFriendCarriesTheHeaderAndTheRowAwayWithThePageUnfaded() {
        paints(ann, avatar = Color.Green, photo = Color.Blue)
        paints(bob, avatar = Color.Red, photo = Color.Blue)
        phone(from = bob) {
            val pillAtRest = onNodeWithTag(VIEWER_PREVIOUS_FRIEND).fetchSemanticsNode().boundsInRoot
            val nameAtRest = nameInHeader()
            onRoot().performTouchInput {
                down(center)
                repeat(DRAG_STEPS) { moveBy(Offset(width * 0.04f, 0f), delayMillis = 16) }
            }
            frames(4)
            val rode = nameInHeader().left - nameAtRest.left
            assertTrue(rode > pillAtRest.width, "the header rode only $rode")
            assertEquals(pillAtRest.left + rode, onNodeWithTag(VIEWER_PREVIOUS_FRIEND).fetchSemanticsNode().boundsInRoot.left, 1f)
            val pixels = onRoot().captureToImage().toPixelMap()
            val avatar = pixels[(nameAtRest.left / 2 + rode).toInt(), nameAtRest.bottom.toInt()]
            val pill = pixels[(pillAtRest.center.x + rode).toInt(), pillAtRest.center.y.toInt()]
            assertEquals(listOf(bob.avatar, ann.avatar), listOf(avatar, pill), "the friend fades on the way")
            onRoot().performTouchInput { up() }
            frames(FRAMES)
        }
    }

    @Test
    fun aNeighboursPhotoIsOnTheirPageBeforeTheirTileOpens() {
        paints(cid, avatar = Color.Green, photo = Color.Magenta)
        cid.tileOpens = false
        phone(from = bob) {
            onRoot().performTouchInput {
                down(Offset(width * 0.9f, centerY))
                repeat(DRAG_STEPS) { moveBy(Offset(-width * 0.075f, 0f), delayMillis = 16) }
            }
            frames(4)
            val pixels = onRoot().captureToImage().toPixelMap()
            val onTheirPage = pixels[pixels.width * 4 / 5, pixels.height / 2]
            assertNull(cid.open)
            assertTrue(oklabDistance(cid.photo, onTheirPage) < SAME_PHOTO, "the neighbour's page shows $onTheirPage")
            onRoot().performTouchInput { up() }
            frames(FRAMES)
            assertNull(screen.betweenFriends)
            assertEquals(1, screen.opened.count { it.phase.showing }, "the friend swiped to does not stay on the screen")
        }
    }

    @Test
    fun aNeighboursTilePhotoIsOnTheirPageBeforeTheirTileOpens() {
        paints(cid, avatar = Color.Green, photo = Color.Magenta)
        cid.inTile = 2
        cid.tileOpens = false
        phone(from = bob) {
            onRoot().performTouchInput {
                down(Offset(width * 0.9f, centerY))
                repeat(DRAG_STEPS) { moveBy(Offset(-width * 0.075f, 0f), delayMillis = 16) }
            }
            frames(4)
            val pixels = onRoot().captureToImage().toPixelMap()
            val onTheirPage = pixels[pixels.width * 4 / 5, pixels.height / 2]
            assertTrue(oklabDistance(cid.photo, onTheirPage) < SAME_PHOTO, "the neighbour's page shows $onTheirPage")
            onRoot().performTouchInput { up() }
            frames(FRAMES)
        }
    }

    @Test
    fun aTileTakesOverTheViewerOfItsFriendAndOffersThePillsPostsToo() {
        paints(cid, avatar = Color.Green, photo = Color.Magenta)
        cid.inTile = 2
        phone(from = bob) {
            swipes(-1)
            assertEquals("Cid_0", shownPost())
            assertEquals(1, screen.opened.size, "the tile opened a second viewer")
            swipes(-1)
            swipes(-1)
            assertEquals("Cid_2", shownPost(), "the post outside the tile is not offered")
            onNodeWithTag(VIEWER_CLOSE).performClick()
            frames(FRAMES)
            assertNull(cid.open, "the tile stays open after its viewer closed")
            assertEquals(emptyList(), screen.opened)
        }
    }

    @Test
    fun aClipSwipedToAndClosedIntoTheTileThatTookItOverKeepsTheScreenAlive() {
        cid.posts.indices.forEach { cid.posts[it] = reel("Cid_$it", 30 - it, start) }
        cid.inTile = 2
        clips = FakeClipDecoder(playhead = 1.seconds, length = 20.seconds, mutedShows = true)
        phone(from = bob) {
            swipes(-1)
            assertEquals("Cid_0", shownPost())
            assertEquals("Cid_0", cid.open, "the tile did not take the clip over")
            closes()
            frames(FRAMES)
            assertEquals(emptyList(), screen.opened)

            bob.open = "Bob_0"
            frames(FRAMES)
            onRoot().performTouchInput { swipe(center, center - Offset(width * 0.5f, 0f), durationMillis = 80) }
            frames(3)
            assertNotNull(screen.betweenFriends, "the clip has already settled")
            closes()
            frames(3)
            tapsTheTile()
            frames(FRAMES)
            if (cid.open == null) tapsTheTile()
            frames(FRAMES)
            assertEquals("Cid_0", cid.open, "the reopened clip is not the tile's")
            closes()
            frames(FRAMES * 2)
            assertTrue(screen.opened.none { it.phase.showing }, "a viewer stays open: ${screen.opened.map { it.phase }}")
            assertNull(cid.open)
        }
    }

    @Test
    fun aTappedTileOffersThePillsPostsBeforeTheNextFriend() {
        paints(cid, avatar = Color.Green, photo = Color.Magenta)
        cid.inTile = 2
        phone(from = cid) {
            assertEquals("Cid_0", shownPost())
            repeat(2) { swipes(-1) }
            assertEquals("Cid_2", shownPost())
            swipes(-1)
            assertEquals("Dan_0", shownPost())
        }
    }

    @Test
    fun aFriendLandingNeverFlashesTheFriendSwipedPast() {
        paints(bob, avatar = Color.Red, photo = Color.Yellow)
        paints(cid, avatar = Color.Green, photo = Color.Magenta)
        phone(from = bob) {
            val problems = landingProblems(from = bob, to = cid, pages = -0.75f) + landingProblems(from = cid, to = bob, pages = 0.75f)
            assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        }
    }

    private fun paints(friend: Friend, avatar: Color, photo: Color) {
        val surface = Surface.makeRasterN32Premul(40, 30)
        surface.canvas.clear(photo.toArgb())
        val file = File.createTempFile(friend.name, ".png").apply { deleteOnExit() }
        file.writeBytes(checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes)
        friend.avatar = avatar
        friend.photo = photo
        friend.posts.indices.forEach { friend.posts[it] = (friend.posts[it] as SeriesItem.Shot).copy(file = file.path) }
    }

    private fun ComposeUiTest.landingProblems(from: Friend, to: Friend, pages: Float): List<String> {
        val headers = mutableListOf<String?>()
        val photos = mutableListOf<String?>()

        fun capture() {
            frames(1)
            val pixels = onRoot().captureToImage().toPixelMap()
            val (old, new) = listOf(from, to).map { pixels.avatarStrength(it.avatar) }
            headers += when {
                maxOf(old, new, pixels.redGreenMix()) < AVATAR_SHOWN -> null
                new > old -> to.name
                else -> from.name
            }
            val middle = pixels[pixels.width / 2, pixels.height / 2]
            photos += listOf(from, to).firstOrNull { oklabDistance(it.photo, middle) < SAME_PHOTO }?.name
        }
        onRoot().performTouchInput { down(Offset(width * if (pages < 0) 0.9f else 0.1f, centerY)) }
        repeat(DRAG_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(width * pages / DRAG_STEPS, 0f), delayMillis = 16) }
            capture()
        }
        onRoot().performTouchInput { up() }
        repeat(FRAMES) { capture() }
        return listOfNotNull(
            handoverOrderProblem("${from.name} to ${to.name}: header", headers, from.name, to.name),
            handoverOrderProblem("${from.name} to ${to.name}: photo", photos, from.name, to.name, gapBefore = true),
        )
    }

    private fun PixelMap.redGreenMix(): Float =
        (0 until HEADER_BOTTOM).maxOf { y -> (0 until width).maxOf { x -> this[x, y].let { it.red + it.green - 2 * it.blue } } }

    private fun PixelMap.avatarStrength(avatar: Color): Float {
        var strongest = 0f
        for (y in 0 until HEADER_BOTTOM) {
            for (x in 0 until width) {
                val at = this[x, y]
                val channels = listOf(at.red to avatar.red, at.green to avatar.green, at.blue to avatar.blue)
                val (own, others) = channels.partition { it.second > 0.5f }
                strongest = maxOf(strongest, own.minOf { it.first } - others.maxOf { it.first })
            }
        }
        return strongest
    }

    @Test
    fun aDragLetGoBeforeHalfwayStaysWithTheFriendAndTheNextOneIsNotSeen() = phone(from = bob) {
        dragsOutAndBack(-0.6f)
        assertEquals("Bob_0", shownPost())
        assertNull(screen.betweenFriends)
        assertNull(cid.open, "the viewer of a friend who was not entered stays open")
        swipes(-1)
        assertEquals("Cid_0", shownPost(), "the friend cannot be entered after a drag back")
    }

    @Test
    fun aSwipeBackReturnsToTheFriendOnTheirLastPost() = phone {
        repeat(2) { swipes(-1) }
        assertEquals("Bob_0", shownPost())
        swipes(1)
        assertEquals("Ann_1", shownPost())
        swipes(1)
        assertEquals("Ann_0", shownPost())
        swipes(1)
        assertEquals("Dan_0", shownPost(), "before the first friend of the room stands the last one")
    }

    @Test
    fun deletingTheNewestOwnPostShowsTheOneBeforeItAndNotTheNextFriend() {
        cid.own = OwnPostActions(delete = { cid.posts.remove(it) })
        phone(from = cid) {
            swipes(-1)
            swipes(-1)
            assertEquals("Cid_2", shownPost())
            repeat(2) { onNodeWithTag(VIEWER_DELETE).performClick() }
            frames(FRAMES)
            assertEquals("Cid_1", screen.shown?.shown?.id)
            assertNull(screen.betweenFriends)
            val row = onAllNodesWithTag(VIEWER_DOTS).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.StateDescription) }
            assertEquals(listOf("2 / 2"), row)
        }
    }

    @Test
    fun theFriendIsLeftEvenWhenTheirLastPostExpiresOnTheWay() = phone(from = bob) {
        onRoot().performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(-width * 0.05f, 0f), delayMillis = 16) }
        }
        frames(4)
        assertNotNull(screen.betweenFriends)
        cid.posts.clear()
        cid.open = null
        frames(4)
        onRoot().performTouchInput { up() }
        frames(FRAMES)
        assertEquals("Bob_0", shownPost())
        assertNull(screen.betweenFriends, "the way to a friend without posts goes on")
        swipes(-1)
        assertEquals("Dan_0", shownPost(), "the friend without posts is still on the way")
    }

    @Test
    fun theShownPostStaysWhenAllPostsOfItsFriendExpire() = phone(from = bob) {
        bob.posts.clear()
        bob.open = null
        frames(FRAMES)
        assertEquals("Bob_0", screen.shown?.shown?.id, "the viewer left the post being watched")
        assertNull(bob.open, "a tile is asked to open a post that is gone")
        swipes(-1)
        assertEquals("Cid_0", shownPost())
        swipes(1)
        assertEquals("Ann_1", shownPost(), "the expired post is offered again")
    }

    @Test
    fun aPostExpiringBeforeTheShownOneDoesNotMoveIt() = phone(from = cid) {
        swipes(-1)
        assertEquals("Cid_1", shownPost())
        ann.posts.removeAt(0)
        cid.posts.removeAt(0)
        repeat(FRAMES) {
            frames(1)
            assertEquals("Cid_1", screen.shown?.shown?.id)
            assertNull(screen.betweenFriends, "the page moved")
        }
        swipes(1)
        assertEquals("Bob_0", shownPost())
    }

    @Test
    fun aCloseRightAfterTheSwipeClosesTheFriendItLandedOn() = phone(from = bob) {
        onRoot().performTouchInput { swipe(center, center - Offset(width * 0.5f, 0f), durationMillis = 80) }
        frames(3)
        onAllNodes(hasTestTag(VIEWER_CLOSE) and isEnabled()).onFirst().performClick()
        frames(FRAMES * 2)
        assertTrue(screen.opened.none { it.phase.showing }, "a viewer stays open: ${screen.opened.map { it.phase }}")
        assertEquals(listOf(null, null, null), listOf(ann.open, bob.open, cid.open))
        assertNull(screen.betweenFriends)
    }

    @Test
    fun aFriendWhosePhotoIsStillOnItsWayHasAPageThatShowsItOnceItArrives() {
        val photo = cid.posts[1] as SeriesItem.Shot
        cid.posts.clear()
        cid.posts += photo.copy(file = null)
        phone(from = bob, room = listOf(ann, bob, cid)) {
            swipes(-1)
            assertEquals("Cid_1", screen.shown?.shown?.id)
            assertEquals("Cid", headerName())
            assertEquals(1, onAllNodesWithTag(NOT_DOWNLOADED_TAG).fetchSemanticsNodes().size)
            cid.posts[0] = photo
            frames(FRAMES)
            assertEquals("Cid_1", shownPost())
            assertEquals(0, onAllNodesWithTag(NOT_DOWNLOADED_TAG).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun aSeriesOfNobodysFriendEndsAtItsLastPost() = phone(from = dan, friends = false) {
        repeat(2) { swipes(-1) }
        assertEquals("Dan_0", shownPost())
        assertTrue(friendSteps().isEmpty())
    }

    @Test
    fun twitchyTouchesLeaveOneFriendOnTheScreen() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches)) {
            show(ann, friends = true)
            var visited = shownFriend()
            chaos(SEED, touches, listOf(CROSSED), cancels = true, restore = ::zoomsOut) {
                if (screen.opened.none { it.phase.showing }) {
                    ann.open = "Ann_1"
                    visited = ann
                    frames(FRAMES)
                }
                var last = screen.betweenFriends

                fun step() {
                    val now = screen.betweenFriends
                    val from = last
                    if (now != null && from != null) assertTrue(abs(now - from) < SHARE_STEP, "${what()}: the friends jumped from $from to $now")
                    assertTrue(screen.opened.count { it.screenPager != null } <= 1, "${what()}: ${screen.opened.size} viewers are open")
                    last = now
                }
                twitch(onRoot(), PhoneWindow.width * REACH, each = ::step)
                wait(MAX_WAIT_FRAMES, ::step)
                val rested = screen.betweenFriends == null && screen.opened.all { it.phase is ViewerPhase.Open || it.phase == ViewerPhase.Closed }
                if (!rested) return@chaos false
                assertAtRest(
                    listOf(
                        RestCheck("viewers") { screen.opened.map { it.phase }.takeIf { all -> all.count { it.showing } > 1 }?.toString() },
                    ),
                )
                shownFriend()?.let {
                    if (it != visited) played(CROSSED)
                    visited = it
                }
                true
            }
        }
    }

    private fun zoomsOut(chaos: Chaos): Boolean {
        val zoom = screen.shown?.zoom?.takeIf { it.zoomed } ?: return false
        zoom.reset()
        chaos.frame()
        return true
    }

    private fun phone(from: Friend = ann, friends: Boolean = true, room: List<Friend> = everybody, late: Friend? = null, scenario: ComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(PhoneWindow) {
            everybody = room
            show(from, friends, late)
            scenario()
        }

    private var everybody = listOf(ann, bob, cid, dan)
    private var joinsLate: () -> Unit = {}
    private fun ComposeUiTest.tapsTheTile() = onAllNodes(isRoot()).onFirst().performTouchInput { click(Offset(TILE_TAP.dp.toPx(), TILE_TAP.dp.toPx())) }

    private var clips: FakeClipDecoder? = null

    private fun ComposeUiTest.closes() = onAllNodes(hasTestTag(VIEWER_CLOSE) and isEnabled()).onFirst().performClick()

    private fun ComposeUiTest.show(from: Friend, friends: Boolean, late: Friend? = null) {
        mainClock.autoAdvance = false
        val ambient = CardAmbient(clips)
        val room = PostRound()
        val all = everybody
        room.ordered(all.map { it.name })
        val joined = all.associateWith { friend ->
            room.friend(
                friend.name,
                PostRingEntry({ friend.name }) { size -> Box(Modifier.size(size).background(friend.avatar).testTag("avatar_${friend.name}")) },
            )
        }
        joined.forEach { (friend, posts) ->
            if (friends && friend != late) room.joins(posts)
        }
        joinsLate = { late?.let { room.joins(joined.getValue(it)) } }
        val first = from.posts.first().id
        if (from.inTile > 0) joined.getValue(from).reveals(first) else from.open = first
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia ambient) {
                MaterialTheme(lightColorScheme(primary = Color.Black)) {
                    CompositionLocalProvider(LocalContentColor provides Color.White) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF304050))) {
                            MediaScreenLayout {
                                Box(Modifier.fillMaxSize(), Alignment.BottomStart) { Box(Modifier.size(4.dp).background(PageCorner)) }
                                val media = LocalMediaScreen.current
                                DisposableEffect(media) {
                                    screen = checkNotNull(media)
                                    onDispose {}
                                }
                                all.forEachIndexed { at, friend -> key(friend.name) { Hosted(friend, joined.getValue(friend), at, friends) } }
                            }
                        }
                    }
                }
            }
        }
        frames(FRAMES)
    }

    @Composable
    private fun Hosted(friend: Friend, posts: FriendPosts, at: Int, friends: Boolean) {
        val items = friend.posts.toList()
        val series = TileSeries(items, emptySet(), owner = posts.owner.takeIf { friends }, ownActions = friend.own)
        if (friend.inTile > 0) return Tiled(friend, posts, series)
        SideEffect { posts.holds(series, open = { if (friend.tileOpens) friend.open = it }) }
        val opened = items.indexOfFirst { it.id == friend.open }
        if (opened < 0) return
        HostedViewer(
            series,
            opened,
            Rect(Offset(40f, 40f + 100f * at), 80f),
            onFullscreen = {},
            onDismiss = { friend.open = null },
        )
    }

    @Composable
    private fun Tiled(friend: Friend, posts: FriendPosts, posted: TileSeries) {
        val items = posted.items.take(friend.inTile)
        val rims = remember { DrawnRims() }
        val opening = rememberTileOpenState(GridKind.DETAIL)
        val viewed = (opening.phase as? TilePhase.Viewing)?.item
        SideEffect {
            posts.holds(posted, open = { if (friend.tileOpens) posts.reveals(it) })
            friend.open = viewed
        }
        val views = remember { listOf(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2))).views(elements { photo(photoOf("tile", start)) }) }
        Box(Modifier.size(200.dp)) {
            CardGrid(
                views,
                GridKind.DETAIL,
                items.first().file,
                null,
                reveal = posts.revealed?.let { Revealing(WidgetKind.PHOTOS, opens = true, onDone = posts::revealDone, serial = it.serial, item = it.id) },
                series = posted.inTiles(items, emptySet(), rims, place = null),
                opening = opening,
            )
        }
    }

    private fun Rect(topLeft: Offset, side: Float) = Rect(topLeft.x, topLeft.y, topLeft.x + side, topLeft.y + side)

    private fun ComposeUiTest.frames(count: Int) = repeat(count) {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.swipes(to: Int) {
        onRoot().performTouchInput { swipe(center, center + Offset(width * 0.4f * to, 0f), durationMillis = 80) }
        frames(FRAMES)
    }

    private fun ComposeUiTest.dragsOutAndBack(pages: Float) {
        onRoot().performTouchInput {
            down(centerRight - Offset(width * 0.1f, 0f))
            repeat(DRAG_STEPS) { moveBy(Offset(width * pages / DRAG_STEPS, 0f), delayMillis = 16) }
            repeat(DRAG_STEPS) { moveBy(Offset(-width * pages / DRAG_STEPS, 0f), delayMillis = 16) }
            repeat(DRAG_STEPS) { moveBy(Offset.Zero, delayMillis = 16) }
            up()
        }
        frames(FRAMES)
    }

    private fun shownFriend(): Friend? = everybody.singleOrNull { it.open != null }

    private fun shownPost(): String? = shownFriend()?.let { screen.shown?.shown?.id }

    private fun ComposeUiTest.friendSteps(): List<CustomAccessibilityAction> = onAllNodesWithTag(POST_RING_NAME, useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty() }

    private fun ComposeUiTest.turnsFriend(by: Int) {
        val step = friendSteps().single { it.label.startsWith(if (by > 0) "Next:" else "Previous:") }
        runOnIdle { step.action() }
    }

    private fun ComposeUiTest.tapsPill(tag: String) {
        val pill = onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.boundsInRoot }.single { it.width > 0f }
        onRoot().performTouchInput { click(pill.center) }
        frames(FRAMES)
    }

    private fun ComposeUiTest.nameInHeader(): Rect = onNodeWithTag(POST_RING_NAME, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.headerName(): String? =
        onNodeWithTag(POST_RING_NAME, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("")

    private companion object {
        const val ROOM_OF_MANY = 12
        const val CHROME_SHOWS = 0.75f
        const val PASSING_PHOTO_RED = 0.35f
        const val SEED = 20261227
        const val TOUCHES = 60
        const val CROSSED = "crossed"
        const val FRAMES = 60
        const val PULL_PX = 60f
        const val PULL_STEPS = 6
        val PageCorner = Color(0xFFCC3355)
        const val DRAG_STEPS = 10
        const val SHARE_STEP = 0.6f
        const val REACH = 0.9f
        const val MAX_WAIT_FRAMES = 60
        const val HEADER_BOTTOM = 72
        const val AVATAR_SHOWN = 0.4f
        const val SAME_PHOTO = 0.1f
        const val TILE_TAP = 60
    }
}
