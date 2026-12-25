package app.fresence.uikit

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable

private val Stood = StoodHeight()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal actual fun systemKeyboardInsets() = KeyboardInsets(now = WindowInsets.ime, rest = WindowInsets.imeAnimationTarget, stood = Stood)
