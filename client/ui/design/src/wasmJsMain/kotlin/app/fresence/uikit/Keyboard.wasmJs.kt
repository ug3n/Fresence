package app.fresence.uikit

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable

private val Stood = StoodHeight()

@Composable
internal actual fun systemKeyboardInsets() = KeyboardInsets(now = WindowInsets.ime, rest = WindowInsets.ime, stood = Stood, comesOnFocus = false)
