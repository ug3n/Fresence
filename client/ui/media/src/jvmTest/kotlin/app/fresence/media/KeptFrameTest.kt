package app.fresence.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class KeptFrameTest {
    private val engine = FakeClipEngine()
    private val opened = mutableStateOf<String?>(null)

    @Test
    fun aClipReopenedAfterItsPlayerClosedDoesNotCutFromItsKeptFrameBackToTheStart() = runSkikoComposeUiTest(PHONE) {
        show()
        watch(CLIP, WATCHED_FRAMES)
        val watched = checkNotNull(drawn())
        assertTrue(watched > 2.seconds, "the clip was not watched past its first second: $watched")
        watch(null, FEW_FRAMES)
        OTHERS.forEach {
            watch(it, SOME_FRAMES)
            watch(null, FEW_FRAMES)
        }
        val before = engine.starts.size
        opened.value = CLIP
        val reopened = List(SOME_FRAMES) {
            play(1)
            drawn()
        }
        assertTrue(engine.starts.size > before, "the reopened clip got no new player")
        val pictures = reopened.filterNotNull()
        assertTrue(pictures.isNotEmpty() && pictures.all { it > watched - SLACK }, "watched to $watched, reopened drawing $reopened")
    }

    private fun ComposeUiTest.drawn(): Duration? = engine.positionIn(onRoot().captureToImage().toPixelMap()[CENTER, CENTER])

    private fun ComposeUiTest.watch(file: String?, frames: Int) {
        opened.value = file
        play(frames)
    }

    private fun ComposeUiTest.show() {
        mainClock.autoAdvance = false
        val host = MediaHost(engine)
        setContent {
            CompositionLocalProvider(LocalMediaHost provides host) {
                Box(Modifier.fillMaxSize()) {
                    opened.value?.let {
                        ClipVideo(it, sound = true, limit = null, onEnded = {}, modifier = Modifier.size(200.dp), onProgress = { _, _ -> })
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.play(frames: Int) = repeat(frames) {
        engine.advance(FRAME)
        mainClock.advanceTimeBy(FRAME.inWholeMilliseconds)
        waitForIdle()
    }

    private companion object {
        const val CLIP = "watched.mp4"
        val OTHERS = listOf("b.mp4", "c.mp4", "d.mp4", "e.mp4")
        val PHONE = Size(360f, 640f)
        const val CENTER = 100
        const val WATCHED_FRAMES = 190
        const val SOME_FRAMES = 20
        const val FEW_FRAMES = 5
        val FRAME = 16.milliseconds
        val SLACK = 200.milliseconds
    }
}
