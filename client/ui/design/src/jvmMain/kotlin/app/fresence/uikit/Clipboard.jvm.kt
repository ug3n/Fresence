package app.fresence.uikit

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.IOException

@OptIn(ExperimentalComposeUiApi::class)
actual fun clipEntryOf(text: String, sensitive: Boolean): ClipEntry = ClipEntry(StringSelection(text))

// On Windows AWT throws IllegalStateException while another app holds the clipboard open.
@OptIn(ExperimentalComposeUiApi::class)
actual fun ClipEntry.plainText(): String? {
    val transferable = nativeClipEntry as? Transferable ?: return null
    return try {
        if (!transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) return null
        transferable.getTransferData(DataFlavor.stringFlavor) as? String
    } catch (_: IllegalStateException) {
        null
    } catch (_: IOException) {
        null
    } catch (_: UnsupportedFlavorException) {
        null
    }
}
