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
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

private const val FRAME_MS = 16L
private const val SETTLED_MS = 700L
private const val POSTS_LABEL = "Your posts"
private const val WAITS_FOR_SPACE = "waits for space on the server"
private const val TIME_LEFT = " left"

@OptIn(ExperimentalTestApi::class)
class PostMenuTest : MainClockTest() {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val live = MutableStateFlow(sample.model.value)
    private val agent = object : Agent by sample {
        override val model = live
    }

    private val mine = live.value.media.items.getValue(Sample.friends).first { it.owner == live.value.me?.account }
    private val picked = mutableListOf<PhotoSource>()

    private fun seed(posts: Int) = live.update { model ->
        val items = if (posts == 0) emptyMap() else mapOf(Sample.friends to (0 until posts).map { n -> mine.at(n) })
        model.copy(media = model.media.copy(items = items, uploads = emptyList()))
    }

    private fun MediaItem.at(n: Int): MediaItem {
        val id = MediaId(ref.id.bytes.toByteArray().also { it[0] = (it[0] + n).toByte() }.toByteString())
        return copy(ref = ref.copy(id = id), postedAt = postedAt?.minus(n.hours), expiresAt = expiresAt + n.hours)
    }

    private lateinit var post: PostState

    private fun ComposeUiTest.menu() {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                post = remember { closing(PostState(agent, Sample.friends, clock, Gallery)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.width(400.dp).heightIn(max = 800.dp)) { PostMenuContent(post, outbox, onSource = { picked += it }) }
                }
            }
        }
        settle()
    }

    private object Gallery : app.fresence.ui.platform.PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }

    private fun ComposeUiTest.settle() = repeat((SETTLED_MS / FRAME_MS).toInt()) { mainClock.advanceTimeBy(FRAME_MS) }

    private fun ComposeUiTest.postsTiles() = onAllNodesWithContentDescription(POSTS_LABEL, useUnmergedTree = true).fetchSemanticsNodes()

    @Test
    fun theCameraAndGalleryTilesReportTheirSource() = runEagerOnMainClock {
        seed(0)
        menu()
        onNodeWithText("Camera").performClick()
        onNodeWithText("Gallery").performClick()

        assertEquals(listOf(PhotoSource.CAMERA, PhotoSource.GALLERY), picked)
    }

    @Test
    fun aFullSetOfPostsTurnsTheSourceTilesOff() = runEagerOnMainClock {
        seed(MAX_POSTS)
        menu()
        onNodeWithText("Camera").performClick()
        onNodeWithText("Gallery").performClick()

        assertTrue(post.ui.full)
        assertTrue(picked.isEmpty(), "a full set still took a new post from $picked")
    }

    @Test
    fun thePostsTileIsAbsentUntilThereIsAPost() = runEagerOnMainClock {
        seed(0)
        menu()
        assertTrue(postsTiles().isEmpty(), "the posts tile showed with no posts")

        seed(1)
        settle()
        assertEquals(1, postsTiles().size)
    }

    @Test
    fun tappingThePostsTileOpensTheList() = runEagerOnMainClock {
        seed(2)
        menu()
        assertFalse(post.ui.postsOpen)

        onNodeWithContentDescription(POSTS_LABEL).performClick()
        settle()

        assertTrue(post.ui.postsOpen)
    }

    @Test
    fun aPostThatWaitsForSpaceSaysSoInTheListInsteadOfTheTimeLeft() = runEagerOnMainClock {
        seed(2)
        val full = PendingState.Held(ClientError.Limit("room_log_server_quota", null))
        live.update { it.copy(pending = listOf(PendingWrite(PendingKind.Photo, PendingTarget.Media(mine.ref.id), full))) }
        menu()
        runOnIdle { post.openPosts() }
        settle()
        assertEquals(1, rowsSaying(WAITS_FOR_SPACE))
        assertEquals(1, rowsSaying(TIME_LEFT))

        live.update { it.copy(pending = emptyList()) }
        settle()
        assertEquals(0, rowsSaying(WAITS_FOR_SPACE))
        assertEquals(2, rowsSaying(TIME_LEFT))
    }

    private fun ComposeUiTest.rowsSaying(text: String) = onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size
}
