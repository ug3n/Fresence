package app.fresence.ui.room.clip

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.fresence.uikit.LocalPageBack

internal expect fun cutLayerProperties(): DialogProperties

@Composable
internal fun CutLayer(ownLayer: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    if (ownLayer) {
        Dialog(onDismissRequest = LocalPageBack.current.acting(onDismiss), properties = cutLayerProperties(), content = content)
    } else {
        content()
    }
}
