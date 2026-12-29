package app.fresence.ui.room.clip

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.fresence.uikit.LocalPageBack

internal expect fun stepLayerProperties(): DialogProperties

@Composable
internal expect fun BareDialogWindow()

@Composable
internal fun StepLayer(ownLayer: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val page = LocalPageBack.current
    val layer: @Composable () -> Unit = {
        if (ownLayer) BareDialogWindow()
        // The window stays above a page opened over the home, so back stays its own.
        CompositionLocalProvider(LocalPageBack provides if (ownLayer) page.copy(enabled = true) else page, content = content)
    }
    if (ownLayer) {
        Dialog(onDismissRequest = page.acting(onDismiss), properties = stepLayerProperties(), content = layer)
    } else {
        layer()
    }
}
