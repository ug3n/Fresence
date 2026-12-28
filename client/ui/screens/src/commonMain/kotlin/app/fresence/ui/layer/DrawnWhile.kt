package app.fresence.ui.layer

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.layer.drawLayer

// A page beyond the viewport stays in the RenderThread frame: Compose does not cull by clip and HWUI quick-rejects only nodes that clip to bounds, so hidden rooms were walked and replayed every frame. The content stays recorded, so showing a page only attaches it.
// HWUI drops the recordings of every child of a node that left the frame, and the next change of the hidden page records all of it again. A page in `attached` stays in the frame at alpha 0, walked but not replayed.
internal fun Modifier.drawnWhile(shown: State<Boolean>, attached: State<Boolean> = shown): Modifier = drawWithCache {
    val content = obtainGraphicsLayer()
    onDrawWithContent {
        content.record { this@onDrawWithContent.drawContent() }
        content.alpha = if (shown.value) 1f else 0f
        if (shown.value || attached.value) drawLayer(content)
    }
}
