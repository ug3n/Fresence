package app.fresence.uikit

import android.content.res.Configuration
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

private val Stood = StoodHeight()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal actual fun systemKeyboardInsets() = KeyboardInsets(
    now = WindowInsets.ime,
    rest = WindowInsets.imeAnimationTarget,
    stood = Stood,
    comesOnFocus = !LocalConfiguration.current.typesOnKeys(),
)

private fun Configuration.typesOnKeys(): Boolean = keyboard != Configuration.KEYBOARD_NOKEYS && hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES
