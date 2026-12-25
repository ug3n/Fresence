package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.fresence.demo.DemoClock
import app.fresence.demo.DemoFault
import app.fresence.demo.SampleAgent
import app.fresence.demo.underFaults
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.room.CRASH_DOT_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration

private const val CLIP_PATH = "clip.mp4"
private const val CRASH_WAIT_MS = 5_000L

private class RecordingPlatform : BarePlatform() {
    override val feedback: FeedbackChannel = object : FeedbackChannel {
        override suspend fun send(report: FeedbackReport): String = "NEW1"
    }

    override val clipRecorder: ClipRecorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = FakeClipSession().apply {
            takeFile = { CLIP_PATH }
            takeLength = Duration.ZERO
            sentFile = { CLIP_PATH }
        }
    }

    override val mediaShare: MediaShare = object : MediaShare {
        override suspend fun share(file: String, mime: String) = MediaShared.SENT
    }
}

@OptIn(ExperimentalTestApi::class)
class DemoPlatformTest : MainClockTest() {
    private val base = RecordingPlatform()

    @Test
    fun aDemoWithoutPlatformFaultsKeepsThePlatformItself() {
        assertSame(base, base.underFaults(emptySet()))
        assertSame(base, base.underFaults(setOf(DemoFault.OFFLINE, DemoFault.REJECT)))
    }

    @Test
    fun aCrashDemoReportsTheLastRunAsCrashedOnce() {
        val platform = base.underFaults(setOf(DemoFault.CRASH))

        assertTrue(platform.takeCrashedLastRun())
        assertFalse(platform.takeCrashedLastRun())
    }

    @Test
    fun aCrashDemoMarksTheGearWithTheCrashDotAndTheAboutRowOffersTell() = runSkikoOnMainClock {
        val actions = CoroutineScope(Dispatchers.Unconfined)
        val state = AppState(SampleAgent(DemoClock()), "0.30.1", actions) {}
        val platform = base.underFaults(setOf(DemoFault.CRASH))
        setContent { TestShell(state, platform, actions, computer = false) }

        waitUntil(timeoutMillis = CRASH_WAIT_MS) { onAllNodesWithTag(CRASH_DOT_TAG).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Fresence closed with an error").performScrollTo().assertExists()
        onNodeWithText("Tell").assertExists()
    }

    @Test
    fun aClipDemoCannotFinishATakeWhileTheTakeItselfRecords() = runOnMainClock {
        val platform = base.underFaults(setOf(DemoFault.CLIP))
        lateinit var session: ClipSession
        setContent { session = checkNotNull(platform.clipRecorder).rememberSession() }

        assertEquals(ClipResult.Failed, runBlocking { session.finish(null) })
        assertEquals(CLIP_PATH, (runBlocking { session.pause() } as ClipResult.Done).value.file)
    }

    @Test
    fun aDemoWithoutTheClipFaultFinishesTakes() = runOnMainClock {
        val platform = base.underFaults(setOf(DemoFault.CRASH))
        lateinit var session: ClipSession
        setContent { session = checkNotNull(platform.clipRecorder).rememberSession() }

        assertEquals(ClipResult.Done(CLIP_PATH), runBlocking { session.finish(null) })
    }

    @Test
    fun aShareDemoCopiesAPhotoAndSavesAClipWithoutTheSystemChooser() = runBlocking {
        val share = checkNotNull(base.underFaults(setOf(DemoFault.SHARE)).mediaShare)

        assertEquals(MediaShared.COPIED, share.share("photo.jpg", "image/jpeg"))
        assertEquals(MediaShared.SAVED, share.share(CLIP_PATH, "video/mp4"))
    }
}
