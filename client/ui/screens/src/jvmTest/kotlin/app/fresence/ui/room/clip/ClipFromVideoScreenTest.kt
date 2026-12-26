package app.fresence.ui.room.clip

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.width
import app.fresence.ui.app.WithRunner
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.DefaultLifetime
import app.fresence.ui.room.sticker.EditorMaxWidth
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private val LongVideo = VideoFile("content://media/picker/trip", 2.minutes, 1920, 1080)
private const val MADE = "made.mp4"

private class RecordingMaker : ClipMaker {
    val cuts = mutableListOf<ClipCut>()

    override suspend fun open(file: String): VideoFile? = null

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

    override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T {
        cuts += cut
        return use(MADE)
    }
}

private class RecordingClips {
    val posted = mutableListOf<Pair<String, Duration>>()

    suspend fun post(path: String, ttl: Duration) {
        posted += path to ttl
    }
}

private class Outcome {
    var sent = false
    var pickedAgain = false
    var dismissed = false
}

@OptIn(ExperimentalTestApi::class)
class ClipFromVideoScreenTest {
    private fun ComposeUiTest.screen(maker: ClipMaker, clips: RecordingClips): Outcome {
        val outcome = Outcome()
        setContent {
            MaterialTheme {
                WithRunner {
                    ClipFromVideoScreen(
                        { make ->
                            make { clips.post(it, DefaultLifetime.duration) }
                            outcome.sent = true
                        },
                        maker,
                        LongVideo,
                        onPickAgain = { outcome.pickedAgain = true },
                        onDismiss = { outcome.dismissed = true },
                    )
                }
            }
        }
        waitForIdle()
        return outcome
    }

    @Test
    fun sendPostsTheFirstAllowedStretchOfALongVideo() = runComposeUiTest {
        val maker = RecordingMaker()
        val clips = RecordingClips()
        val outcome = screen(maker, clips)

        onNodeWithContentDescription("Send").performClick()
        waitForIdle()

        assertEquals(listOf(ClipCut(Duration.ZERO, ClipMaxLength)), maker.cuts)
        assertEquals(listOf(MADE to DefaultLifetime.duration), clips.posted)
        assertTrue(outcome.sent)
    }

    @Test
    fun aNewerVideosButtonsStayLiveWhileAnOlderCutEncodes() = runComposeUiTest {
        val encoding = CompletableDeferred<Unit>()
        val maker = object : ClipMaker by RecordingMaker() {
            override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T {
                encoding.await()
                return use(MADE)
            }
        }
        var video by mutableStateOf(LongVideo)
        setContent {
            MaterialTheme { WithRunner { ClipFromVideoScreen({ make -> make { } }, maker, video, onPickAgain = {}, onDismiss = {}) } }
        }
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()

        video = VideoFile("content://media/picker/other", 2.minutes, 1920, 1080)
        waitForIdle()

        onNodeWithContentDescription("Delete").assertIsEnabled()
    }

    @Test
    fun galleryOpensThePickerAgain() = runComposeUiTest {
        val outcome = screen(RecordingMaker(), RecordingClips())

        onNodeWithContentDescription("Gallery").performClick()

        assertTrue(outcome.pickedAgain)
    }

    @Test
    fun deleteLeavesWithoutSending() = runComposeUiTest {
        val maker = RecordingMaker()
        val outcome = screen(maker, RecordingClips())

        onNodeWithContentDescription("Delete").performClick()

        assertTrue(outcome.dismissed)
        assertTrue(maker.cuts.isEmpty())
    }

    @Test
    fun theVideoStripOfAWideWindowDoesNotStretchToItsEdges() = runComposeUiTest {
        screen(RecordingMaker(), RecordingClips())

        val window = onRoot().getUnclippedBoundsInRoot()
        val panel = onNodeWithTag(CLIP_TRIM_PANEL_TAG).getUnclippedBoundsInRoot()

        assertTrue(window.width > EditorMaxWidth + ClipTrimInset * 2, "the window is no wider than the strip: $window")
        assertEquals(EditorMaxWidth, panel.width)
        assertEquals((window.left + window.right) / 2, (panel.left + panel.right) / 2)
    }
}
