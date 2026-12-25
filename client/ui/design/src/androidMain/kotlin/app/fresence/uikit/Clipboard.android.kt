package app.fresence.uikit

import android.content.ClipData
import android.os.PersistableBundle
import androidx.compose.ui.platform.ClipEntry

// ClipDescription.EXTRA_IS_SENSITIVE appears in API 33 (minSdk is lower); systems before it ignore the key.
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

const val OWN_CLIP_LABEL = "fresence"

actual fun clipEntryOf(text: String, sensitive: Boolean): ClipEntry {
    val data = ClipData.newPlainText(OWN_CLIP_LABEL, text)
    if (sensitive) data.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    return ClipEntry(data)
}

actual fun ClipEntry.plainText(): String? = clipData.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
