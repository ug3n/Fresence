package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import kotlinx.coroutines.launch

expect fun clipEntryOf(text: String, sensitive: Boolean = false): ClipEntry

expect fun ClipEntry.plainText(): String?

suspend fun Clipboard.plainText(): String? = attempt { getClipEntry()?.plainText() }.getOrNull()

/** A `sensitive` text is kept out of the system's clipboard preview. */
@Composable
fun rememberCopy(): (text: String, sensitive: Boolean) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return { text, sensitive -> scope.launch { clipboard.setClipEntry(clipEntryOf(text, sensitive)) } }
}

@Composable
fun rememberPaste(onText: (String) -> Unit): () -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onText)
    return { scope.launch { clipboard.plainText()?.trim()?.let(latest) } }
}
