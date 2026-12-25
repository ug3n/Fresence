package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.MediaId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val SETTLED_MS = 700L
private const val PHONE_WIDTH = 360
private const val RETRY = "Retry"
private const val MAX_REASON_LINES = 2

@OptIn(ExperimentalTestApi::class)
class PostRowFailureLayoutTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val agent = object : Agent by sample {
        override suspend fun deleteMedia(media: MediaId) = throw ClientError.Offline
    }

    private object Gallery : app.fresence.ui.platform.PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }

    @Test
    fun failedPostRowReasonFitsTwoLinesAndKeepsRetry() = runEagerOnMainClock {
        mainClock.autoAdvance = false
        lateinit var post: PostState
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                post = remember { closing(PostState(agent, Sample.friends, clock, Gallery)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.width(PHONE_WIDTH.dp).heightIn(max = 800.dp)) { PostMenuContent(post, outbox) }
                }
            }
        }
        runOnIdle { post.openPosts() }
        repeat((SETTLED_MS / FRAME_MS).toInt()) { mainClock.advanceTimeBy(FRAME_MS) }
        runOnIdle { post.delete(post.ui.posts.first { it.rooms.size > 1 }.media) }
        repeat((SETTLED_MS / FRAME_MS).toInt()) { mainClock.advanceTimeBy(FRAME_MS) }

        onNodeWithText(RETRY).assertExists()
        val reasons = onAllNodes(hasText("onnection", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(reasons.isNotEmpty(), "the failed row says nothing about the connection")
        reasons.forEach { node ->
            val layout = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
            assertTrue(layout.single().lineCount <= MAX_REASON_LINES, "the reason wraps over ${layout.single().lineCount} lines")
        }
        assertTextsLaidOut()
    }
}
