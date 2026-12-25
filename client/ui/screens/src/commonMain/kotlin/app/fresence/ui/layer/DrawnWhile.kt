package app.fresence.ui.layer

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.layer.drawLayer

// A page beyond the viewport stays in the RenderThread frame: Compose does not cull by clip and HWUI quick-rejects only nodes that clip to bounds, so hidden rooms were walked and replayed every frame. The content stays recorded, so showing a page only attaches it.
internal fun Modifier.drawnWhile(shown: State<Boolean>): Modifier = drawWithCache {
    val content = obtainGraphicsLayer()
    onDrawWithContent {
        content.record { this@onDrawWithContent.drawContent() }
        if (shown.value) drawLayer(content)
    }
}
