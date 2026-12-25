package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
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
import app.fresence.ui.app.showsText
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.onboarding.sample.Sample
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

private const val FAB_LABEL = "Photos and clips"
private const val POSTS_LABEL = "Your posts"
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

    @Test
    fun theNotSentBadgeOpensTheConnectionPanel() = runEagerOnMainClock {
        assertTrue(outbox.ui.failed.size == 1, "the sample model holds one failed upload")
        layer()
        assertTrue(showsText(NOT_SENT))

        onNodeWithContentDescription(POSTS_LABEL).performClick()
        waitForIdle()

        assertTrue(host.open, "the connection panel did not open")
        assertFalse(post.ui.postsOpen, "the posts list opened instead of the panel")
    }

    private fun holdOneUpload(reason: String) = runBlocking {
        agent.model.value.media.uploads.forEach { agent.cancelUpload(it.id) }
        agent.uploadRefusal = ClientError.Limit(reason, null)
        agent.post(LocalFile("held.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false)
    }

    @Test
    fun anUploadHeldByTheOwnQuotaLeavesOwnPostsReachableFromThePostsTile() = runEagerOnMainClock {
        holdOneUpload("media_quota")
        layer()
        assertTrue(showsText(NOT_SENT))

        onNodeWithContentDescription(POSTS_LABEL).performClick()
        waitForIdle()

        assertTrue(post.ui.postsOpen, "own posts cannot be reached to delete one")
        assertFalse(host.open)
    }

    @Test
    fun anUploadHeldByTheServerQuotaStillOpensTheConnectionPanel() = runEagerOnMainClock {
        holdOneUpload("media_server_quota")
        layer()
        assertTrue(showsText(NOT_SENT))

        onNodeWithContentDescription(POSTS_LABEL).performClick()
        waitForIdle()

        assertTrue(host.open, "the connection panel did not open")
        assertFalse(post.ui.postsOpen)
    }

    @Test
    fun withoutAFailedUploadThePostsTileStillOpensThePostsList() = runEagerOnMainClock {
        runBlocking { agent.retryUpload(outbox.ui.failed.single().id) }
        layer()
        assertFalse(showsText(NOT_SENT))

        onNodeWithContentDescription(POSTS_LABEL).performClick()
        waitForIdle()

        assertFalse(host.open)
        assertTrue(post.ui.postsOpen)
    }
}
