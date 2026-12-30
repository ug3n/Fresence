package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.dust.VIEWER_DUST
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipStills
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.shown
import app.fresence.card.tile.tile
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaPosting
import app.fresence.model.RoomId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.Heard
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.deleteOwnPosts
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.media_deleted_photo
import app.fresence.ui.resources.posts_seen_in
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.OwnCard
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.captureToImage
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.resources.loadString
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class ViewerRoomsTest : MainClockTest() {
    private val clock = DemoClock()
    private var agent = SampleAgent(clock)
    private val back = TestBack()
    private var roomsFail = false
    private lateinit var post: PostState

    @Test
    fun theViewerOpenedFromTheOwnTileDeletesInOneTapAndUndoBringsThePostBack() = tileViewer(posts = 2) {
        val before = post.ui.posts.map { it.media }
        val pill = onNodeWithTag(VIEWER_ROOMS, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

        onNodeWithTag(VIEWER_DELETE).performClick()
        settle()
        assertEquals(1, post.ui.posts.size)
        assertEquals(before.toSet(), onServer())
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)
        val undo = onNode(hasText("Undo")).fetchSemanticsNode().boundsInRoot
        assertTrue(undo.center.y in pill.top..pill.bottom, "Undo at $undo is outside the row of the rooms at $pill")
        val notice = onNodeWithTag(NOTICE_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(notice.right - undo.right < notice.height, "the notice $notice stretches past Undo at $undo")

        onNode(hasText("Undo")).performClick()
        settle()
        assertEquals(before, post.ui.posts.map { it.media })
        mainClock.advanceTimeBy(UNDO_WINDOW.inWholeMilliseconds)
        assertEquals(before.toSet(), onServer())
    }

    @Test
    fun aDeleteFromTheTileViewerReachesTheServerWhenUndoLeaves() = tileViewer(posts = 2) {
        onNodeWithTag(VIEWER_DELETE).performClick()
        settle()
        assertEquals(2, onServer().size)
        mainClock.advanceTimeBy(UNDO_WINDOW.inWholeMilliseconds)
        settle()
        assertEquals(1, onServer().size)
        timeLeft().assertExists()
    }

    @Test
    fun theRowOfTheRoomsDoesNotBlinkWhileUndoGivesWayToThePill() = tileViewer(posts = 2) {
        val row = onNodeWithTag(VIEWER_ROOMS_LINE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onNodeWithTag(VIEWER_DELETE).performClick()
        settle()
        mainClock.advanceTimeBy(UNDO_WINDOW.inWholeMilliseconds - 2 * SETTLE_MS)
        onNode(hasText("Undo")).assertExists()
        val drawn = List(HANDOFF_FRAMES) {
            mainClock.advanceTimeByFrame()
            contrastIn(row)
        }
        timeLeft().assertExists()
        onAllNodes(hasText("Undo")).assertCountEquals(0)
        assertTrue(drawn.min() > drawn.first() / 2, "the row of the rooms blinks while Undo gives way: $drawn")
    }

    @Test
    fun onAPhoneTheOnlyRoomOfAPostIsNotNamedAndTheTimeLeftIs() = tileViewer(posts = 1) {
        onAllNodes(hasText("Weekend", substring = true) and inTheRow, useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText(LEFT, substring = true) and inTheRow, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun theLightboxPillNamesOnlyTheRooms() = tileViewer(posts = 1, window = LIGHTBOX) {
        onAllNodes(hasText("Weekend", substring = true) and inTheRow, useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasText(LEFT, substring = true) and inTheRow, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun withOneRoomTheViewerNamesNoRoomAndStillDeletes() {
        agent = sampleAgentIn(setOf(Sample.weekend))
        tileViewer(posts = 1) {
            onAllNodes(seenIn, useUnmergedTree = true).assertCountEquals(0)
            onAllNodes(hasText("Weekend", substring = true) and inTheRow, useUnmergedTree = true).assertCountEquals(0)
            onNodeWithTag(VIEWER_DELETE).performClick()
            settle()
            assertEquals(0, post.ui.posts.size)
        }
    }

    @Test
    fun withTwoRoomsTheViewerOffersToChangeWhereThePostIsSeen() {
        agent = sampleAgentIn(setOf(Sample.weekend, Sample.friends))
        tileViewer(posts = 1) {
            onAllNodes(seenIn, useUnmergedTree = true).assertCountEquals(1)
            onAllNodesWithTag(VIEWER_DELETE).assertCountEquals(1)
        }
    }

    private val seenIn = SemanticsMatcher("seen in") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == "Seen in" && SemanticsProperties.Disabled !in it.config
    }

    private fun sampleAgentIn(rooms: Set<RoomId>) =
        SampleAgent(clock, sampleModel(clock.now()).let { it.copy(rooms = it.rooms.filter { room -> room.id in rooms }) })

    @Test
    fun theRoomsPillDoesNotBlinkWhenPagingToTheNextPhoto() = tileViewer(posts = 2, apart = 20.minutes) {
        val row = onNodeWithTag(VIEWER_ROOMS_LINE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun page() = onNodeWithTag(VIEWER_DOTS).fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        val before = page()
        val still = contrastIn(row)

        onAllNodes(isRoot()).onFirst().performTouchInput { swipeLeft() }
        val drawn = List(PAGE_FRAMES) {
            mainClock.advanceTimeByFrame()
            contrastIn(row)
        }

        assertNotEquals(before, page(), "the swipe did not turn the page")
        assertTrue(drawn.min() > still / 2, "the pill blinks between two photos of one room: $drawn")
    }

    private fun ComposeUiTest.contrastIn(row: Rect): Float {
        val map = onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()
        val bare = map[row.left.toInt(), row.top.toInt()]
        return (row.left.toInt() until row.right.toInt() step 2).maxOf { x -> oklabDistance(map[x, row.center.y.toInt()], bare) }
    }

    @Test
    fun theDeletedPhotoTurnsToDustInTheViewerAndTheDustLeaves() = tileViewer(posts = 2) {
        onAllNodesWithTag(VIEWER_DUST).assertCountEquals(0)
        onNodeWithTag(VIEWER_DELETE).performClick()
        mainClock.advanceTimeBy(DUST_FLIES_MS)
        onAllNodesWithTag(VIEWER_DUST).assertCountEquals(1)
        assertEquals(1, post.ui.posts.size)
        settle()
        onAllNodesWithTag(VIEWER_DUST).assertCountEquals(0)
    }

    @Test
    fun aDoubleTapOnTheTrashDeletesOnlyThePhotoThatWasOnScreen() = tileViewer(posts = 2) {
        onNodeWithTag(VIEWER_DELETE).performClick()
        mainClock.advanceTimeBy(DOUBLE_TAP_MS)
        onNodeWithTag(VIEWER_DELETE).performClick()
        settle()
        assertEquals(1, post.ui.posts.size)
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)
        onNodeWithTag(VIEWER_DELETE).performClick()
        settle()
        assertEquals(0, post.ui.posts.size)
    }

    @Test
    fun theOnlyPostOfTheTileClosesItsViewerAndKeepsUndoOnTheScreen() = tileViewer(posts = 1) {
        onNodeWithTag(VIEWER_DELETE).performClick()
        settle()
        settle()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(0)
        assertEquals(0, post.ui.posts.size)
        onNode(hasText("Undo")).performClick()
        settle()
        assertEquals(1, post.ui.posts.size)
    }

    @Test
    fun theRoomsOfThePostChangeInTheViewerAndTheTogglesFoldBackIntoThePill() = tileViewer(posts = 1) {
        timeLeft().performClick()
        settle()
        inRooms("Friends").performClick()
        settle()
        assertEquals(setOf(Sample.weekend, Sample.friends), roomsOfThePost())
        mainClock.advanceTimeBy(ROOMS_STAY_AFTER_TOGGLE.inWholeMilliseconds)
        settle()
        inRooms("Weekend, Friends", "Friends, Weekend").assertExists()
    }

    @Test
    fun aTapOnThePhotoClosesTheOpenListOfRoomsAndKeepsTheViewer() = tileViewer(posts = 1) {
        timeLeft().performClick()
        settle()
        inRooms("Friends").assertExists()
        onRoot().performTouchInput { click(Offset(PHONE.width.value / 2, PHONE.height.value / 2)) }
        settle()
        inRooms("Friends").assertDoesNotExist()
        timeLeft().assertExists()
    }

    @Test
    fun aTapOnAPhotoInTheWideLightboxKeepsTheViewerAndItsClose() = tileViewer(posts = 1, window = LIGHTBOX) {
        onRoot().performTouchInput { click(Offset(LIGHTBOX.width.value / 2, LIGHTBOX.height.value / 2)) }
        settle()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)
    }

    @Test
    fun aTapOutsideTheLightboxClosesTheOpenListOfRoomsAndKeepsTheViewer() = tileViewer(posts = 1, window = LIGHTBOX) {
        val outside = Offset(OUTSIDE_LIGHTBOX, LIGHTBOX.height.value / 2)
        inRooms("Weekend").performClick()
        settle()
        onRoot().performTouchInput { click(outside) }
        settle()
        inRooms("Friends").assertDoesNotExist()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)

        onRoot().performTouchInput { click(outside) }
        settle()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(0)
    }

    @Test
    fun escapeClosesTheOpenListOfRoomsBeforeTheViewer() = tileViewer(posts = 1) {
        // A click moves focus off the stage, and only a real window turns the unheard Escape into Back.
        onAllNodes(hasText(LEFT, substring = true) and hasClickAction() and inTheRow).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        settle()
        inRooms("Friends").assertDoesNotExist()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)

        onRoot().performKeyInput { pressKey(Key.Escape) }
        settle()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(0)
    }

    @Test
    fun backClosesTheOpenListOfRoomsBeforeTheViewer() = tileViewer(posts = 1) {
        timeLeft().performClick()
        settle()
        runOnIdle { back.back() }
        settle()
        inRooms("Friends").assertDoesNotExist()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)

        runOnIdle { back.back() }
        settle()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(0)
    }

    @Test
    fun theBackKeyClosesTheOpenListOfRoomsBeforeTheViewer() = tileViewer(posts = 1) {
        onAllNodes(hasText(LEFT, substring = true) and hasClickAction() and inTheRow).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onRoot().performKeyInput { pressKey(Key.Back) }
        settle()
        inRooms("Friends").assertDoesNotExist()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)

        onRoot().performKeyInput { pressKey(Key.Back) }
        settle()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(0)
    }

    @Test
    fun aRoomThatDoesNotChangeSaysSoInTheViewerAndATapTriesAgain() = tileViewer(posts = 1) {
        roomsFail = true
        timeLeft().performClick()
        settle()
        inRooms("Friends").performClick()
        settle()
        assertEquals(setOf(Sample.weekend), roomsOfThePost())
        assertEquals(1, post.ui.failures.size)

        roomsFail = false
        onAllNodes(hasText("offline", substring = true, ignoreCase = true).or(hasText("wrong", substring = true)) and inTheRow, useUnmergedTree = true)
            .onFirst().performClick()
        settle()
        assertEquals(setOf(Sample.weekend, Sample.friends), roomsOfThePost())
    }

    @Test
    fun theOpenRoomsAndTheirFailureStandUnderTheNameOnAPhone() = tileViewer(posts = 1) {
        val name = onNodeWithTag(POST_RING_NAME, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun top() = onAllNodes(hasClickAction() and inTheRow).fetchSemanticsNodes().minOf { it.boundsInRoot.top }
        roomsFail = true
        timeLeft().performClick()
        settle()
        assertTrue(top() >= name.bottom, "the open rooms at ${top()} cover the name $name")

        inRooms("Friends").performClick()
        settle()
        assertEquals(1, post.ui.failures.size)
        assertTrue(top() >= name.bottom, "the failure at ${top()} covers the name $name")
    }

    @Test
    fun aTapOnTheUpperPartOfTheQuietLineOpensTheRooms() = tileViewer(posts = 1) {
        val line = onNodeWithTag(VIEWER_ROOMS_LINE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { click(Offset(line.center.x, line.top + 2f)) }
        settle()
        inRooms("Friends").assertExists()
    }

    private val inTheRow = hasAnyAncestor(hasTestTag(VIEWER_ROOMS))

    private fun ComposeUiTest.timeLeft() = onAllNodes(hasText(LEFT, substring = true) and inTheRow, useUnmergedTree = true).onFirst()

    private fun ComposeUiTest.inRooms(vararg names: String) =
        onAllNodes(names.map { hasText(it) }.reduce { a, b -> a or b } and inTheRow, useUnmergedTree = true).onFirst()

    private fun onServer(): Set<MediaId> = agent.model.value.media.items.values.flatten().filter { it.owner == Sample.me }.map { it.ref.id }.toSet()

    private fun roomsOfThePost(): Set<RoomId> = agent.model.value.media.items.filterValues { items -> items.any { it.owner == Sample.me } }.keys

    private fun ComposeUiTest.settle() = mainClock.advanceTimeBy(SETTLE_MS)

    private fun PersonUi.withoutPosts() = copy(card = card.copy(row = emptyList(), detail = emptyList(), posts = emptyList()))

    private fun PersonUi.withPostsInATile(): PersonUi {
        val held = card.posts.associate { it.element.id to it.element }
        return copy(card = card.copy(row = listOf(shown(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 4, rows = 1)), held))))
    }

    private fun tileViewer(posts: Int, window: DpSize = PHONE, apart: Duration = 1.seconds, check: ComposeUiTest.() -> Unit) = runEagerOnMainClock {
        runBlocking {
            listOf(Res.string.action_undo, Res.string.media_deleted_photo, Res.string.posts_seen_in).forEach { loadString(it) }
            agent.deleteOwnPosts()
            repeat(posts) {
                agent.post(LocalFile("shot-$it"), Kind.KIND_PHOTO, setOf(Sample.weekend), 1.hours, notify = false)
                clock.advance(apart)
            }
        }
        val posting = object : MediaPosting by agent {
            override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) {
                if (roomsFail) throw ClientError.Failed("offline")
                agent.setMediaRooms(media, rooms)
            }
        }
        val ids = onServer()
        agent.mediaOnScreen(ids)
        runBlocking { agent.model.first { model -> model.media.files.keys.containsAll(ids) } }
        val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)).apply { show("card", ids) }
        post = closing(PostState(posting, Sample.weekend, clock, null))
        setContent {
            Heard(back)
            MaterialTheme {
                val model by agent.model.collectAsState()
                val room = checkNotNull(roomUi(model, Sample.weekend, clock.now()))
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(
                    now,
                    LocalRunner provides rememberRunner(rememberCoroutineScope()),
                    LocalMinute provides rememberMinute(now),
                    *LocalCardAmbient providesWithMedia remember { CardAmbient(null, ClipStills()) },
                ) {
                    MediaScreenLayout(Modifier.size(window)) {
                        Box(Modifier.fillMaxSize()) {
                            RoomCards(
                                room.copy(cards = room.cards.filterIsInstance<PersonUi>().map { if (it.me) it.withPostsInATile() else it.withoutPosts() }),
                                onUpdate = {},
                                onLeave = {},
                                Modifier.fillMaxSize(),
                                media = files,
                                own = remember { OwnCard(null, null, null, post) },
                                layout = LayoutClass.PHONE,
                            )
                            PostLayer(post, remember { closing(OutboxState(agent)) }, null, BarePlatform(), desktop = true)
                        }
                    }
                    NoticeHost(LocalRunner.current.notices)
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Photo", useUnmergedTree = true).performClick()
        settle()
        onAllNodesWithTag(VIEWER_CLOSE).assertCountEquals(1)
        check()
    }

    private companion object {
        const val LEFT = " left"
        val PHONE = DpSize(400.dp, 800.dp)
        val LIGHTBOX = DpSize(1000.dp, 760.dp)
        const val OUTSIDE_LIGHTBOX = 50f
        const val SETTLE_MS = 1_000L
        const val PAGE_FRAMES = 60
        const val DUST_FLIES_MS = 300L
        const val DOUBLE_TAP_MS = 150L
        const val HANDOFF_FRAMES = 150
    }
}
