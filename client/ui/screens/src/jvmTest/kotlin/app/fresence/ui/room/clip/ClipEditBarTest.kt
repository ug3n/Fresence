package app.fresence.ui.room.clip

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.media.FakeClipEngine
import app.fresence.media.LocalMediaHost
import app.fresence.media.MediaHost
import app.fresence.ui.app.assertLabelsDoNotOverlap
import app.fresence.ui.platform.ClipFrames
import app.fresence.ui.platform.ClipTake
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class ClipEditBarTest {
    private val noFrames = ClipFrames { _, _, _ -> flowOf(null) }

    @Test
    fun playbackThatReachedTheEndStartsOver() = runComposeUiTest {
        val engine = FakeClipEngine(length = TAKE_LENGTH)
        val editor = ClipEditor(ClipTake("take.mp4", TAKE_LENGTH))
        editor.edits = editor.edits.commit(editor.edits.endAt(TRIM_END))
        val host = MediaHost(engine)
        mainClock.autoAdvance = false
        setContent { MaterialTheme { CompositionLocalProvider(LocalMediaHost provides host) { ClipTrimPlayer(editor, Modifier.size(PHONE_WIDTH)) } } }
        fun playUntil(done: () -> Boolean) {
            repeat(PLAY_STEPS) {
                if (done()) return
                engine.advance(STEP)
                mainClock.advanceTimeBy(STEP.inWholeMilliseconds)
                waitForIdle()
            }
            assertTrue(done(), "the playback stands at ${editor.position}")
        }
        playUntil { editor.position >= TRIM_END * 3 / 4 }
        playUntil { editor.position in STEP..TRIM_END / 2 }
    }

    @Test
    fun theFirstDecodedFrameStandsInForTheOnesStillDecoding() = runComposeUiTest {
        val slow = ClipFrames { _, _, _ ->
            flow {
                emit(redFrame())
                awaitCancellation()
            }
        }
        val editor = ClipEditor(ClipTake("take.mp4", TAKE_LENGTH))
        setContent { MaterialTheme { Box(Modifier.width(PHONE_WIDTH)) { TrimStrip(editor, slow) } } }
        waitForIdle()
        assertSlotsAreRed()
    }

    @Test
    fun aDecodedFrameFadesInWithoutTheStripShowingThrough() = runComposeUiTest {
        val decoded = CompletableDeferred<Unit>()
        val slow = ClipFrames { _, _, _ ->
            flow {
                decoded.await()
                repeat(SLOTS) { emit(redFrame()) }
            }
        }
        val editor = ClipEditor(ClipTake("take.mp4", TAKE_LENGTH, cover = redFrame()))
        setContent { MaterialTheme { Box(Modifier.width(PHONE_WIDTH)) { TrimStrip(editor, slow) } } }
        waitForIdle()
        mainClock.autoAdvance = false
        decoded.complete(Unit)
        repeat(FADE_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertSlotsAreRed()
        }
    }

    @Test
    fun controlsOnANarrowPhoneDoNotCoverTheTime() = runComposeUiTest {
        val editor = ClipEditor(ClipTake("take.mp4", 10.seconds))
        setContent { MaterialTheme { ClipTrimPanel(editor, noFrames, Modifier.width(PHONE_WIDTH)) } }
        onRoot().assertLabelsDoNotOverlap()
    }

    @Test
    fun controlsAfterAnEditDoNotCoverTheTime() = runComposeUiTest {
        val editor = ClipEditor(ClipTake("take.mp4", 10.seconds))
        editor.edits = editor.edits.commit(editor.edits.endAt(7.seconds)).toggleSound()
        setContent { MaterialTheme { ClipTrimPanel(editor, noFrames, Modifier.width(PHONE_WIDTH)) } }
        onRoot().assertLabelsDoNotOverlap()
    }
}

private val PHONE_WIDTH = 360.dp
private fun redFrame() = ImageBitmap(8, 8).apply { Canvas(this).drawRect(0f, 0f, 8f, 8f, Paint().apply { color = Color.Red }) }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertSlotsAreRed() {
    val strip = onRoot().captureToImage().toPixelMap()
    val empty = (1..SLOTS).filter { slot -> strip[strip.width * (2 * slot - 1) / (2 * SLOTS), strip.height / 2].let { it.red < 0.9f || it.green > 0.1f } }
    assertTrue(empty.isEmpty(), "slots $empty of the strip show what is under the frames")
}

private val TAKE_LENGTH = 3.seconds
private val TRIM_END = 2.seconds
private val STEP = 100.milliseconds
private const val PLAY_STEPS = 60
private const val SLOTS = 8
private const val FADE_FRAMES = 20
