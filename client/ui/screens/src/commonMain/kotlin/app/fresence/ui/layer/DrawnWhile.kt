package app.fresence.ui.layer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.layer.drawLayer
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.tile.RoomStillness
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

// HWUI drops the recordings of every child of a node that left the frame, and the next change or show of the page records all of it again.
// A page just hidden stays in the frame at alpha 0, walked but not replayed, until the screen rests; there it leaves and is recorded anew.
@Stable
internal class PageRecording(private val shown: () -> Boolean) {
    var attached by mutableStateOf(false)
        private set
    var renewals by mutableIntStateOf(0)
        private set

    private var frameWithoutThePage = CompletableDeferred<Unit>()

    val visible: Boolean get() = shown()

    suspend fun follow(rest: suspend () -> Unit) {
        snapshotFlow(shown).collectLatest { shown ->
            if (shown) {
                attached = true
            } else if (attached) {
                rest()
                frameWithoutThePage = CompletableDeferred()
                attached = false
                frameWithoutThePage.await()
                renewals++
            }
        }
    }

    fun leftOutOfFrame() {
        frameWithoutThePage.complete(Unit)
    }
}

@Composable
internal fun rememberPageRecording(shown: () -> Boolean, rest: suspend () -> Unit = rememberCoveredRest(shown)): PageRecording {
    val recording = remember(shown) { PageRecording(shown) }
    LaunchedEffect(recording) { recording.follow(rest) }
    return recording
}

@Composable
internal fun rememberCoveredRest(shown: () -> Boolean, moving: () -> Boolean = LocalLivePaused.current): suspend () -> Unit {
    val stillness = remember { RoomStillness() }
    LaunchedEffect(stillness, shown, moving) { stillness.watch(moving) { !shown() } }
    return remember(stillness) { { snapshotFlow { stillness.calm }.first { it } } }
}

// A page beyond the viewport stays in the RenderThread frame: Compose does not cull by clip and HWUI quick-rejects only nodes that clip to bounds, so hidden rooms were walked and replayed every frame. The content stays recorded, so showing a page only attaches it.
internal fun Modifier.drawnWhile(page: PageRecording): Modifier = drawWithCache {
    val content = obtainGraphicsLayer()
    onDrawWithContent {
        page.renewals
        content.record { this@onDrawWithContent.drawContent() }
        content.alpha = if (page.visible) 1f else 0f
        if (page.visible || page.attached) drawLayer(content) else page.leftOutOfFrame()
    }
}
