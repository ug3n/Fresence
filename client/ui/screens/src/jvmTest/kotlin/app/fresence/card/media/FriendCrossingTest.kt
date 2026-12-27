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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.PhoneWindow
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.shot
import app.fresence.media.ViewerPhase
import app.fresence.ui.app.TileTime
import app.fresence.uikit.Chaos
import app.fresence.uikit.RestCheck
import app.fresence.uikit.chaos
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class FriendCrossingTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")

    private inner class Friend(val name: String, count: Int, val seenAtFirst: Set<String> = emptySet()) {
        val posts = mutableStateListOf(*Array<SeriesItem>(count) { shot("${name}_$it", 30 - it, start) })
        var open by mutableStateOf<String?>(null)
        var cameIntoSight = 0
        var arriving: () -> Boolean = { false }
    }

    private val ann = Friend("Ann", 2)
    private val bob = Friend("Bob", 1)
    private val cid = Friend("Cid", 3, seenAtFirst = setOf("Cid_0"))
    private val dan = Friend("Dan", 1, seenAtFirst = setOf("Dan_0"))
    private lateinit var screen: MediaScreen

    @Test
    fun aSwipePastTheLastPostOpensTheNextFriendAndClosesThePreviousOne() = phone {
        swipes(-1)
        assertEquals("Ann_1", shownPost())
        swipes(-1)
        assertEquals("Bob_0", shownPost())
        assertEquals(listOf(null, "Bob_0", null), listOf(ann.open, bob.open, cid.open))
        assertTrue(bob.cameIntoSight > 0, "Bob's card stays out of sight, so the photo has nowhere to land")
        assertEquals("Bob", headerName())
    }

    @Test
    fun theNextFriendOpensOnTheirFirstNewPostAndAFriendWithNothingNewIsSkipped() = phone(from = bob) {
        swipes(-1)
        assertEquals("Cid_1", shownPost())
        repeat(4) { swipes(-1) }
        assertEquals("Cid_2", shownPost(), "Dan has no new posts")
        onAllNodesWithTag(VIEWER_NEXT_FRIEND).fetchSemanticsNodes().let { assertTrue(it.isEmpty(), "an avatar of nobody after the last friend") }
    }

    @Test
    fun aTapOnTheAvatarInThePanelFliesItIntoTheHeader() = phone {
        val from = avatar("Bob")
        onNodeWithTag(VIEWER_NEXT_FRIEND).performClick()
        var last = from
        val way = mutableListOf(from)
        repeat(FRAMES) {
            frames(1)
            val now = avatar("Bob")
            assertTrue((now.center - last.center).getDistance() < AVATAR_STEP, "the avatar jumped from $last to $now")
            last = now
            way += now
        }
        assertEquals("Bob_0", shownPost())
        assertTrue(last.center.y < from.center.y / 4f, "the avatar rests at $last")
        assertTrue(way.any { it.center.y in from.center.y * 0.3f..from.center.y * 0.8f }, "no frame shows the avatar on its way: $way")
    }

    @Test
    fun aDragLetGoBeforeHalfwayStaysWithTheFriendAndTheNextOneIsNotSeen() = phone(from = bob) {
        dragsOutAndBack(-0.6f)
        assertEquals("Bob_0", shownPost())
        assertNull(screen.crossed)
        assertNull(cid.open, "the viewer of a friend who was not entered stays open")
        assertFalse(cid.arriving())
        swipes(-1)
        assertEquals("Cid_1", shownPost(), "the friend cannot be entered after a drag back")
    }

    @Test
    fun aSwipeBackReturnsToTheFriendOnThePostTheyWereLeftOn() = phone {
        repeat(2) { swipes(-1) }
        assertEquals("Bob_0", shownPost())
        swipes(1)
        assertEquals("Ann_1", shownPost())
        swipes(1)
        assertEquals("Ann_0", shownPost())
        swipes(1)
        assertEquals("Ann_0", shownPost(), "there is nobody before the friend the viewer was opened on")
    }

    @Test
    fun theFriendIsLeftEvenWhenTheirLastPostExpiresOnTheWay() = phone(from = bob) {
        onRoot().performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(-width * 0.05f, 0f), delayMillis = 16) }
        }
        frames(4)
        assertNotNull(screen.crossed)
        cid.posts.clear()
        cid.open = null
        frames(4)
        assertNull(screen.crossed, "the way to a friend without posts goes on")
        onRoot().performTouchInput { up() }
        frames(FRAMES)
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
        assertNull(screen.crossed)
    }

    @Test
    fun aFriendWhosePhotoIsStillOnItsWayIsNextOnceItArrives() {
        val photo = cid.posts[1] as SeriesItem.Shot
        cid.posts.clear()
        cid.posts += photo.copy(file = null)
        phone(from = bob) {
            swipes(-1)
            assertEquals("Bob_0", shownPost())
            cid.posts[0] = photo
            frames(FRAMES)
            onNodeWithTag(VIEWER_NEXT_FRIEND).performClick()
            frames(FRAMES)
            assertEquals("Cid", shownFriend()?.name)
        }
    }

    @Test
    fun aSeriesOfNobodysFriendEndsAtItsLastPost() = phone(from = dan, friends = false) {
        repeat(2) { swipes(-1) }
        assertEquals("Dan_0", shownPost())
        assertTrue(onAllNodesWithTag(VIEWER_NEXT_FRIEND).fetchSemanticsNodes().isEmpty())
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
                var last = screen.crossed

                fun step() {
                    val now = screen.crossed
                    val from = last
                    if (now != null && from != null) assertTrue(abs(now - from) < SHARE_STEP, "${what()}: the friends jumped from $from to $now")
                    assertTrue(screen.opened.count { it.screenPager != null } <= 2, "${what()}: ${screen.opened.size} viewers are open")
                    last = now
                }
                twitch(onRoot(), PhoneWindow.width * REACH, each = ::step)
                wait(MAX_WAIT_FRAMES, ::step)
                val rested = screen.crossed == null && screen.opened.all { it.phase is ViewerPhase.Open || it.phase == ViewerPhase.Closed }
                if (!rested) return@chaos false
                assertAtRest(
                    listOf(
                        RestCheck("viewers") { screen.opened.map { it.phase }.takeIf { all -> all.count { it.showing } > 1 }?.toString() },
                        RestCheck("arriving") { listOf(ann, bob, cid).filter { it.arriving() }.map { it.name }.takeIf { it.isNotEmpty() }?.toString() },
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

    private fun phone(from: Friend = ann, friends: Boolean = true, scenario: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(PhoneWindow) {
        show(from, friends)
        scenario()
    }

    private fun ComposeUiTest.show(from: Friend, friends: Boolean) {
        mainClock.autoAdvance = false
        val room = PostRound()
        val all = listOf(ann, bob, cid, dan)
        room.ordered(all.map { it.name })
        val joined = all.associateWith { friend ->
            room.friend(friend.name, PostRingEntry({ friend.name }) { size -> Box(Modifier.size(size).testTag("avatar_${friend.name}")) })
        }
        joined.forEach { (friend, posts) ->
            friend.arriving = { posts.arriving }
            if (friends) room.joins(posts)
        }
        from.open = from.posts.first().id
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme(lightColorScheme(primary = Color.Black)) {
                    CompositionLocalProvider(LocalContentColor provides Color.White) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF304050))) {
                            MediaScreenLayout {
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
        SideEffect { posts.holds(items, friend.seenAtFirst, open = { friend.open = it }) { friend.cameIntoSight++ } }
        val opened = items.indexOfFirst { it.id == friend.open }
        if (opened < 0) return
        HostedViewer(
            TileSeries(items, emptySet(), owner = posts.owner.takeIf { friends }),
            opened,
            Rect(Offset(40f, 40f + 100f * at), 80f),
            onFullscreen = {},
            onDismiss = { friend.open = null },
        )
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

    private fun shownFriend(): Friend? = listOf(ann, bob, cid, dan).singleOrNull { it.open != null }

    private fun shownPost(): String? = shownFriend()?.let { "${it.name}_${screen.shown?.screenPager?.currentPage}" }

    private fun ComposeUiTest.headerName(): String? =
        onNodeWithTag(POST_RING_NAME, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("")

    private fun ComposeUiTest.avatar(name: String): Rect {
        val inHeader = onAllNodes(hasTestTag("avatar_$name") and hasAnyAncestor(hasTestTag(VIEWER_HEADER)), useUnmergedTree = true).fetchSemanticsNodes()
        return (inHeader.firstOrNull() ?: onNodeWithTag("avatar_$name", useUnmergedTree = true).fetchSemanticsNode()).boundsInRoot
    }

    private companion object {
        const val SEED = 20261227
        const val TOUCHES = 60
        const val CROSSED = "crossed"
        const val FRAMES = 60
        const val DRAG_STEPS = 10
        const val AVATAR_STEP = 160f
        const val SHARE_STEP = 0.6f
        const val REACH = 0.9f
        const val MAX_WAIT_FRAMES = 60
    }
}
