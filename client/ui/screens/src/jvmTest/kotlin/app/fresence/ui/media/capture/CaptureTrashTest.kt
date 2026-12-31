package app.fresence.ui.media.capture

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.model.UploadStatus
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

private const val SETTLE_MS = 1000L
private const val AWAY_MS = 400L
private const val FRAMES = 60

private val thumbnail = SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and
    (hasContentDescription("Photo") or hasContentDescription("Video")) and isEnabled()

@OptIn(ExperimentalTestApi::class)
class CaptureTrashTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val state = AppState(agent, "0.30.1", actions) {}
    private val session = FakeClipSession { Duration.ZERO }

    private val platform = object : BarePlatform() {
        override val clipRecorder = object : ClipRecorder {
            override val permitted = true

            override suspend fun requestPermissions() = true

            @Composable
            override fun rememberSession(): ClipSession = session
        }
    }

    private fun mine(): Int {
        val model = agent.model.value
        return model.media.items.values.flatten().filter { it.owner == model.me?.account }.distinctBy { it.ref.id }.size
    }

    private fun ComposeUiTest.yourPosts() {
        val underWay = agent.model.value.media.uploads.count { it.status !is UploadStatus.Failed }
        runBlocking { repeat(MAX_POSTS - mine() - underWay) { agent.post(LocalFile("/tmp/p.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false) } }
        setContent { TestShell(state, platform, actions, computer = false, clock = clock) }
        waitForIdle()
        onNode(hasContentDescription("Camera") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        waitForIdle()
        openPage()
        waitForIdle()
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.openPage() = onNode(hasContentDescription("Your posts")).performClick()

    private fun ComposeUiTest.trash() = onNodeWithTag(CAPTURE_LEFT_TAG, useUnmergedTree = true).performClick()

    private fun ComposeUiTest.pass(millis: Long = SETTLE_MS) = mainClock.advanceTimeBy(millis)

    private fun ComposeUiTest.thumbnails() = onAllNodes(thumbnail).fetchSemanticsNodes()

    private fun ComposeUiTest.assertArmed(armed: Boolean) = onAllNodes(hasContentDescription("Tap again to delete"), useUnmergedTree = true)
        .assertCountEquals(if (armed) 1 else 0)

    @Test
    fun theTrashArmedOnOnePostDoesNotDeleteAnother() = runSkikoOnMainClock {
        yourPosts()
        val before = mine()

        trash()
        pass(AWAY_MS)
        assertArmed(true)
        onAllNodes(thumbnail)[1].performClick()
        pass(AWAY_MS)
        assertArmed(false)
        onAllNodes(thumbnail)[0].performClick()
        pass(AWAY_MS)
        assertArmed(false)
        trash()
        pass()

        assertEquals(before, mine())
    }

    @Test
    fun theTrashLeftArmedOnThePageIsNotArmedOnComingBack() = runSkikoOnMainClock {
        yourPosts()
        val before = mine()

        trash()
        pass(AWAY_MS)
        assertArmed(true)
        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).performClick()
        pass(AWAY_MS)
        openPage()
        pass(AWAY_MS)
        assertArmed(false)
        trash()
        pass()

        assertEquals(before, mine())
    }

    @Test
    fun aFastDoubleTapOnTheTrashDeletesOnePost() = runSkikoOnMainClock {
        yourPosts()
        val before = mine()

        trash()
        trash()
        pass()

        assertEquals(before - 1, mine())
        assertEquals(before - 1, thumbnails().size)
        assertArmed(false)
    }

    @Test
    fun theThumbnailsSlideIntoTheGapOfADeletedPost() = runSkikoOnMainClock {
        yourPosts()
        val started = thumbnails().associate { it.id to it.positionInRoot }
        val survivors = started.keys - thumbnails().single { it.config[SemanticsProperties.Selected] }.id

        trash()
        pass(AWAY_MS)
        trash()
        val paths = List(FRAMES) {
            mainClock.advanceTimeByFrame()
            thumbnails().associate { it.id to it.positionInRoot }
        }

        assertEquals(survivors, paths.last().keys)
        survivors.forEach { id ->
            val path = listOf(started.getValue(id)) + paths.map { it.getValue(id) }
            val way = (path.last() - path.first()).getDistance()
            val longestStep = path.zipWithNext { from, to -> (to - from).getDistance() }.max()
            assertTrue(way > 0f, "thumbnail $id stayed behind the gap")
            assertTrue(longestStep < way / 2, "thumbnail $id jumped $longestStep of $way in one frame")
        }
    }
}
