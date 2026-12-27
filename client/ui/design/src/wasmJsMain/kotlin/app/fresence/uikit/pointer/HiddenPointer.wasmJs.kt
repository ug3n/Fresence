package app.fresence.uikit.pointer

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.fromKeyword

@OptIn(ExperimentalComposeUiApi::class)
actual val HiddenPointer: PointerIcon = PointerIcon.fromKeyword("none")
