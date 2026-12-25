package app.fresence.uikit

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry

@OptIn(ExperimentalComposeUiApi::class)
actual fun clipEntryOf(text: String, sensitive: Boolean): ClipEntry = ClipEntry.withPlainText(text)

actual fun ClipEntry.plainText(): String? = null
