package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val SETTLED_MS = 700L
private const val PHONE_WIDTH = 400
private const val RETRY = "Retry"
private const val NOTIFY_FRIENDS = "Notify friends"
private const val NOT_NOTIFIED = "No connection to the server"
private const val DELETE_PHOTO = "Delete photo"
private const val NOT_CHANGED = "No connection to the server"

@OptIn(ExperimentalTestApi::class)
class PostCardFailureTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private var offline = true
    private val notifiedMedia = mutableListOf<MediaId>()
    private val live = MutableStateFlow(
        sample.model.value.let { model ->
            val mine = model.media.items.getValue(Sample.friends).first { it.owner == model.me?.account }
            model.copy(media = model.media.copy(items = mapOf(Sample.friends to listOf(mine.copy(notifyAt = null))), uploads = emptyList()))
        },
    )
    private val agent = object : Agent by sample {
        override val model = live

        override suspend fun notifyMedia(media: MediaId) = if (offline) throw ClientError.Offline else notifiedMedia += media

        override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) = if (offline) throw ClientError.Offline else sample.setMediaRooms(media, rooms)
    }

    private object Gallery : app.fresence.ui.platform.PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }

    private lateinit var post: PostState
    private var chosen: MediaId? = null
    private val media get() = chosen!!

    private fun ComposeUiTest.card() {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                post = remember { closing(PostState(agent, Sample.friends, clock, Gallery)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.width(PHONE_WIDTH.dp).heightIn(max = 900.dp)) { PostMenuContent(post, outbox) }
                }
            }
        }
        frames()
        runOnIdle { chosen = post.ui.posts.first { !it.notified }.media }
        runOnIdle { post.open(media) }
        frames()
    }

    private fun ComposeUiTest.frames() = repeat((SETTLED_MS / FRAME_MS).toInt()) { mainClock.advanceTimeBy(FRAME_MS) }

    @Test
    fun aFailedNotifyTurnsTheBellIntoRetryInTheButtonRowAndNothingAboveMoves() = runEagerOnMainClock {
        card()
        val before = onNodeWithText(DELETE_PHOTO).fetchSemanticsNode().boundsInRoot.top
        runOnIdle { post.notify(media) }
        frames()

        onNode(hasText(RETRY) and hasClickAction() and hasContentDescription(NOT_NOTIFIED)).assertExists()
        onAllNodes(hasContentDescription(NOTIFY_FRIENDS)).assertCountEquals(0)
        assertEquals(before, onNodeWithText(DELETE_PHOTO).fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun retryInTheButtonRowSendsTheNotifyAgainAndClearsTheFailure() = runEagerOnMainClock {
        card()
        runOnIdle { post.notify(media) }
        frames()
        offline = false

        onNode(hasText(RETRY) and hasClickAction()).performClick()
        frames()

        onAllNodes(hasText(RETRY)).assertCountEquals(0)
        assertEquals(listOf(media), notifiedMedia)
    }

    @Test
    fun aFailedRoomChangeShowsTheReasonWithRetryInOneRowAndRetrySendsItAgain() = runEagerOnMainClock {
        card()
        val target = post.ui.targets.first { t -> post.ui.posts.single { it.media == media }.rooms.none { it.id == t.id } }
        runOnIdle { post.togglePosted(media, target.id) }
        frames()

        onNodeWithText(NOT_CHANGED).assertExists()
        onAllNodes(hasText(RETRY) and hasClickAction()).assertCountEquals(1)
        assertEquals(PostAct.ROOMS, post.ui.failures[media]?.act)

        offline = false
        onNode(hasText(RETRY) and hasClickAction()).performClick()
        frames()

        onAllNodes(hasText(RETRY)).assertCountEquals(0)
        assertTrue(post.ui.failures.isEmpty())
    }
}
