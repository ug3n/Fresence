package app.fresence.media

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class)
class ClipSlotTest {
    private val engine = FakeClipEngine()
    private val opened = mutableStateOf<String?>(null)
    private var viewerEnded = false

    @Test
    fun aPlayingClipTileWhoseSlotNeverCameOpensInTheViewerPlayingInsteadOfEndedAtOnce() = runSkikoComposeUiTest(PHONE) {
        show()
        play(SETTLE_FRAMES)
        val still = FILES.filter { engine.running(it) == 0 }
        assertEquals(1, still.size, "two silent slots should leave exactly one of ${FILES.size} tiles without a decoder, still: $still")
        opened.value = still.single()
        play(SETTLE_FRAMES)
        assertTrue(!viewerEnded, "the viewer ended a clip the moment it opened, because its tile never got a decoder slot")
        val at = engine.position(still.single())
        assertTrue(at != null && at > Duration.ZERO, "the viewer did not play the clip, it shows $at")
    }

    private fun ComposeUiTest.show() {
        mainClock.autoAdvance = false
        val host = MediaHost(engine)
        setContent {
            CompositionLocalProvider(LocalMediaHost provides host) {
                Column {
                    FILES.forEach { ClipVideo(it, sound = false, limit = null, onEnded = {}, modifier = Modifier.size(40.dp)) }
                    opened.value?.let {
                        ClipVideo(it, sound = true, limit = null, onEnded = { viewerEnded = true }, modifier = Modifier.size(200.dp), onProgress = { _, _ -> })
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
        val FILES = listOf("a.mp4", "b.mp4", "c.mp4")
        val PHONE = Size(360f, 640f)
        const val SETTLE_FRAMES = 20
        val FRAME = 16.milliseconds
    }
}
