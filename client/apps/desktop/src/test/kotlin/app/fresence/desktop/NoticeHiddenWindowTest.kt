package app.fresence.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Notices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

private const val FRAME_NANOS = 16_000_000L
private const val SECOND_NANOS = 1_000_000_000L
private const val HIDDEN_SECONDS = 60
private const val SETTLE_FRAMES = 30

class NoticeHiddenWindowTest {
    @Test
    fun aNoticeOnAHiddenWindowIsStillThereWhenItComesBack() {
        val window = onWindow { Window() }
        try {
            window.draw(SETTLE_FRAMES)
            window.scope.launch { window.notices.show(Notice("You were removed from Cabin", window = 6.seconds)) }
            window.draw(SETTLE_FRAMES)
            assertNotNull(window.notices.shown, "the notice never showed, so hiding it proves nothing")

            window.shown = false
            window.draw(SETTLE_FRAMES)
            window.skip(HIDDEN_SECONDS * SECOND_NANOS)
            window.shown = true
            window.draw(SETTLE_FRAMES)
            assertNotNull(window.notices.shown, "the time the window was hidden used up the notice")

            window.draw((6 * SECOND_NANOS / FRAME_NANOS).toInt())
            assertNull(window.notices.shown, "the notice never lapsed once it was seen for its whole duration")
        } finally {
            onWindow { window.close() }
        }
    }

    private class Window : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        val notices = Notices()
        val scope = CoroutineScope(Dispatchers.Main)
        var shown by mutableStateOf(true)
        private var nanos = 0L
        private val scene = ImageComposeScene(400, 600, coroutineContext = Dispatchers.Main) {
            CompositionLocalProvider(LocalLifecycleOwner provides this) {
                WhileSeen(shown) {
                    Box(Modifier.fillMaxSize()) { NoticeHost(notices) }
                }
            }
        }

        fun draw(frames: Int) = repeat(frames) {
            onWindow {
                Snapshot.sendApplyNotifications()
                nanos += FRAME_NANOS
                scene.render(nanos).close()
            }
        }

        fun skip(gapNanos: Long) {
            nanos += gapNanos
        }

        fun close() {
            scope.cancel()
            scene.close()
        }
    }
}

private fun <T> onWindow(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }
