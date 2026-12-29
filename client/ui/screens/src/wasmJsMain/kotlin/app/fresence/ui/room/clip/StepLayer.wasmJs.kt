package app.fresence.ui.room.clip

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun stepLayerProperties(): DialogProperties = DialogProperties(
    dismissOnClickOutside = false,
    usePlatformDefaultWidth = false,
    scrimColor = Color.Transparent,
    animateTransition = false,
)

@Composable
internal actual fun BareDialogWindow() = Unit
