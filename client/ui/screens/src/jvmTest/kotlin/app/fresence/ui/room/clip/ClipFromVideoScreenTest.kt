package app.fresence.ui.room.clip

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.width
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.SendChoice
import app.fresence.ui.room.sticker.EditorMaxWidth
import app.fresence.uikit.Answer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private val LongVideo = VideoFile("content://media/picker/trip", 2.minutes, 1920, 1080)
private object StillMaker : ClipMaker {
    override suspend fun open(file: String): VideoFile? = null

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

    override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T =
        error("the editor encodes nothing itself")
}

internal fun directSend(onSend: (ClipCut) -> Unit = {}) = DirectSend(
    object : ClipSender {
        override val uiState = MutableStateFlow(
            object : SendChoice {
                override val targets = emptyList<RoomChoice>()
                override val chosen = emptySet<RoomId>()
                override val canPost = true
            },
        )
        override val sendFailure = Answer<ClientError> { Duration.ZERO }

        override fun toggle(target: RoomId) = Unit

        override fun resetChoice() = Unit

        override suspend fun deliver(file: LocalFile, kind: MediaKind, cover: ImageBitmap?, quiet: Boolean): UploadId? = null
    },
    onSend,
)

private class Outcome {
    val sent = mutableListOf<ClipCut>()
    var pickedAgain = false
    var dismissed = false
}

@OptIn(ExperimentalTestApi::class)
class ClipFromVideoScreenTest : MainClockTest() {
    private fun ComposeUiTest.screen(): Outcome {
        val outcome = Outcome()
        setContent {
            MaterialTheme {
                WithRunner {
                    ClipFromVideoScreen(
                        directSend { outcome.sent += it },
                        StillMaker,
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
    fun sendHandsOverTheFirstAllowedStretchOfALongVideo() = runOnMainClock {
        val outcome = screen()

        onNodeWithText("Send").performClick()
        waitForIdle()

        assertEquals(listOf(ClipCut(Duration.ZERO, ClipMaxLength)), outcome.sent)
    }

    @Test
    fun galleryOpensThePickerAgain() = runOnMainClock {
        val outcome = screen()

        onNodeWithContentDescription("Gallery").performClick()

        assertTrue(outcome.pickedAgain)
    }

    @Test
    fun deleteLeavesWithoutSending() = runOnMainClock {
        val outcome = screen()

        onNodeWithContentDescription("Delete").performClick()

        assertTrue(outcome.dismissed)
        assertTrue(outcome.sent.isEmpty())
    }

    @Test
    fun theVideoStripOfAWideWindowDoesNotStretchToItsEdges() = runOnMainClock {
        screen()

        val window = onRoot().getUnclippedBoundsInRoot()
        val panel = onNodeWithTag(CLIP_TRIM_PANEL_TAG).getUnclippedBoundsInRoot()

        assertTrue(window.width > EditorMaxWidth + ClipTrimInset * 2, "the window is no wider than the strip: $window")
        assertEquals(EditorMaxWidth, panel.width)
        assertEquals((window.left + window.right) / 2, (panel.left + panel.right) / 2)
    }
}
