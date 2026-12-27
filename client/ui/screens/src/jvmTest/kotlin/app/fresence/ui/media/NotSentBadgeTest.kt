package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.onboarding.sample.Sample
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

private const val FAB_LABEL = "Photos and clips"
private const val NOT_SENT = "1 not sent"

@OptIn(ExperimentalTestApi::class)
class NotSentBadgeTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val post by lazy { closing(PostState(agent, Sample.friends, clock, null)) }
    private val outbox by lazy { closing(OutboxState(agent)) }
    private val host by lazy { ConnectionPanelHost(closing(ConnectionState(agent, clock, grace = Duration.ZERO))) }

    private fun ComposeUiTest.layer() {
        setContent {
            MaterialTheme {
                TileTime(clock.now()) {
                    WithRunner {
                        Box(Modifier.size(400.dp, 800.dp)) {
                            PostLayer(post, outbox, null, BarePlatform(), desktop = false, connection = host)
                        }
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithContentDescription(FAB_LABEL).performClick()
        waitForIdle()
    }

    private fun holdOneUpload(reason: String) = runBlocking {
        agent.model.value.media.uploads.forEach { agent.cancelUpload(it.id) }
        agent.uploadRefusal = ClientError.Limit(reason, null)
        agent.post(LocalFile("held.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false)
    }

    private fun ComposeUiTest.notSent() = onAllNodesWithContentDescription(NOT_SENT)

    @Test
    fun aNotSentThumbOpensTheConnectionPanel() = runEagerOnMainClock {
        assertTrue(outbox.ui.failed.size == 1, "the sample model holds one failed upload")
        layer()

        notSent().assertCountEquals(1)[0].performClick()
        waitForIdle()

        assertTrue(host.open, "the connection panel did not open")
        assertEquals(null, post.ui.viewing)
    }

    @Test
    fun anUploadHeldByAQuotaStandsBesideTheOwnPostsToDelete() = runEagerOnMainClock {
        for (reason in listOf("media_quota", "media_server_quota")) {
            holdOneUpload(reason)
            waitForIdle()
            assertEquals(1, outbox.ui.failed.size, reason)
        }
        layer()

        val failed = notSent().assertCountEquals(1)[0].fetchSemanticsNode().boundsInRoot
        val posted = onAllNodesWithTag(POST_THUMB_TAG)[0]
        assertTrue(failed.right <= posted.fetchSemanticsNode().boundsInRoot.left, "the failed upload does not stand first")
        posted.performClick()
        waitForIdle()

        assertFalse(host.open)
        assertEquals(post.ui.posts.first().media, post.ui.viewing)
    }

    @Test
    fun anUploadSentAgainLeavesTheStrip() = runEagerOnMainClock {
        layer()
        runBlocking { agent.retryUpload(outbox.ui.failed.single().id) }
        waitForIdle()

        notSent().assertCountEquals(0)
    }
}
