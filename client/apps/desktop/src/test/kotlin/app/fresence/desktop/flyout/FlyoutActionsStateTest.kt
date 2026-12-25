package app.fresence.desktop.flyout

import app.fresence.ui.feedback.LogReports
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock

class FlyoutActionsStateTest {
    @Test
    fun previewsALinkedPictureDroppedOnTheOpenPhotoPanel() = runBlocking {
        val state = FlyoutActionsState(LogReports { Clock.System.now() }, this, OkHttpClient())
        state.show(FlyoutPanel.Photo())
        state.drop(html("<img src=\"data:image/png;base64,${Base64.getEncoder().encodeToString(PNG)}\">"))
        coroutineContext[Job]!!.children.toList().joinAll()
        val preview = assertIs<FlyoutPanel.Preview>(state.panel)
        assertEquals(PNG.toList(), File(preview.path).readBytes().toList())
    }

    private fun html(markup: String) = object : Transferable {
        private val flavor = DataFlavor("text/html;class=java.lang.String")
        override fun getTransferDataFlavors() = arrayOf(flavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == this.flavor
        override fun getTransferData(flavor: DataFlavor) = markup
    }

    private companion object {
        val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
