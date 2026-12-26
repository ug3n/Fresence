package app.fresence.card.media.unfold

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.media.MediaViewerState

@Stable
class CardMediaPlace {
    var viewer: MediaViewerState? by mutableStateOf(null)
    var lift: ListLift? by mutableStateOf(null)
    val p: Float get() = viewer?.flight?.p ?: 0f

    internal fun leave(gone: MediaViewerState) {
        if (viewer === gone) viewer = null
    }
}
