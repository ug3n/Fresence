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
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

private const val FRAME_MS = 16L
private const val SETTLED_MS = 700L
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
    fun aPostThatWaitsForSpaceSaysSoInsteadOfTheTimeLeft() = runEagerOnMainClock {
        seed(2)
        val full = PendingState.Held(ClientError.Limit("room_log_server_quota", null))
        live.update { it.copy(pending = listOf(PendingWrite(PendingKind.Photo, PendingTarget.Media(mine.ref.id), full))) }
        menu()
        assertEquals(1, thumbsSaying(WAITS_FOR_SPACE))
        assertEquals(1, thumbsSaying(TIME_LEFT))

        live.update { it.copy(pending = emptyList()) }
        settle()
        assertEquals(0, thumbsSaying(WAITS_FOR_SPACE))
        assertEquals(2, thumbsSaying(TIME_LEFT))
    }

    private fun ComposeUiTest.thumbs() = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true)

    private fun ComposeUiTest.thumbsSaying(text: String) =
        onAllNodes(hasContentDescription(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun theStripIsAbsentUntilThereIsAPost() = runEagerOnMainClock {
        seed(0)
        menu()
        onAllNodesWithTag(POST_STRIP_TAG, useUnmergedTree = true).assertCountEquals(0)

        seed(1)
        settle()
        thumbs().assertCountEquals(1)
    }

    @Test
    fun oneTapOnAThumbOpensItsPostInTheViewer() = runEagerOnMainClock {
        seed(2)
        menu()

        thumbs()[1].performClick()
        settle()

        assertEquals(post.ui.posts[1].media, post.ui.viewing)
    }

    @Test
    fun aFullStripOpensOnTheNewestPost() = runEagerOnMainClock {
        seed(MAX_POSTS)
        menu()
        val newest = post.ui.posts.maxBy { checkNotNull(it.postedAt) }.media

        val strip = onNodeWithTag(POST_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        val drawn = thumbs().fetchSemanticsNodes().withIndex().filter { it.value.boundsInRoot.width >= PostThumbSide.value * density.density - 1f }
        assertTrue(drawn.isNotEmpty() && drawn.all { it.value.boundsInRoot.right <= strip.right }, "a thumb is cut at the right edge: $strip")
        thumbs()[drawn.last().index].performClick()
        settle()
        assertEquals(newest, post.ui.viewing)
    }
}
