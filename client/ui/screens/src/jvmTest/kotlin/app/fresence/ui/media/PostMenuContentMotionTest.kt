package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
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
import kotlinx.coroutines.flow.update
import okio.ByteString.Companion.toByteString
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

private const val FRAME_MS = 16L
private const val SETTLED_MS = 700L
private const val WINDOW_WIDTH = 400
private const val WINDOW_HEIGHT = 800
private const val JUMP_SHARE = 0.6f
private const val HOST_TAG = "menu_host"

@OptIn(ExperimentalTestApi::class)
class PostMenuContentMotionTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val live = MutableStateFlow(sample.model.value)
    private val agent = object : Agent by sample {
        override val model = live

        override suspend fun deleteMedia(media: MediaId) = live.update { model ->
            model.copy(media = model.media.copy(items = model.media.items.mapValues { (_, items) -> items.filter { it.ref.id != media } }))
        }
    }

    private val mine = live.value.media.items.getValue(Sample.friends).first { it.owner == live.value.me?.account }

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
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                post = remember { closing(PostState(agent, Sample.friends, clock, Gallery)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.width(WINDOW_WIDTH.dp).heightIn(max = WINDOW_HEIGHT.dp).testTag(HOST_TAG)) { PostMenuContent(post, outbox) }
                }
            }
        }
        frames((SETTLED_MS / FRAME_MS).toInt())
    }

    private object Gallery : app.fresence.ui.platform.PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }

    private fun ComposeUiTest.frames(count: Int, each: () -> Unit = {}) = repeat(count) {
        mainClock.advanceTimeBy(FRAME_MS)
        each()
    }

    private fun ComposeUiTest.hostHeight() = onNodeWithTag(HOST_TAG).fetchSemanticsNode().boundsInRoot.height

    private fun ComposeUiTest.assertGlides(name: String, tops: List<Float>) {
        val moved = abs(tops.last() - tops.first())
        val biggest = tops.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(moved > 8f, "$name: it did not move at all: $tops")
        assertTrue(biggest < moved * JUMP_SHARE, "$name: it jumped $biggest of $moved in one frame: $tops")
    }

    @Test
    fun aDeletedPostLeavesTheStripWithoutTheThumbsAfterItJumping() = runEagerOnMainClock {
        seed(3)
        menu()
        fun last() = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().maxOf { it.boundsInRoot.right }
        val ends = mutableListOf(last())
        runOnIdle { post.delete(post.ui.posts.first().media) }
        frames((SETTLED_MS / FRAME_MS).toInt()) { ends += last() }

        assertGlides("the thumb after the deleted one", ends)
    }

    @Test
    fun theFirstPostGrowsTheMenuInsteadOfJumpingIt() = runEagerOnMainClock {
        seed(0)
        menu()
        val heights = mutableListOf(hostHeight())
        seed(1)
        frames((SETTLED_MS / FRAME_MS).toInt()) { heights += hostHeight() }

        assertGlides("the menu", heights)
    }

    @Test
    fun theLastDeletedPostShrinksTheMenuInsteadOfJumpingIt() = runEagerOnMainClock {
        seed(1)
        menu()
        val heights = mutableListOf(hostHeight())
        runOnIdle { post.delete(post.ui.posts.single().media) }
        frames((SETTLED_MS / FRAME_MS).toInt()) { heights += hostHeight() }

        assertGlides("the menu", heights)
    }
}
