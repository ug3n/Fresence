package app.fresence.desktop.flyout

import app.fresence.desktop.droppedFiles
import app.fresence.desktop.tempDir
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.platform.TakenMedia
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class FlyoutActionsStateTest {
    private val reports = LogReports { Instant.parse("2026-12-28T12:00:00Z") }

    @Test
    fun previewsALinkedPictureDroppedOnTheOpenPhotoPanel() = runBlocking {
        val state = FlyoutActionsState(reports, this, OkHttpClient(), {}) {}
        state.show(FlyoutPanel.Photo())
        state.drop(html("<img src=\"data:image/png;base64,${Base64.getEncoder().encodeToString(PNG)}\">"))
        coroutineContext[Job]!!.children.toList().joinAll()
        val preview = assertIs<FlyoutPanel.Preview>(state.panel)
        assertEquals(PNG.toList(), File(preview.path).readBytes().toList())
    }

    @Test
    fun photosDroppedTogetherOnTheFlyoutAllGoToTheWindow() = runBlocking {
        var windows = 0
        val opened = mutableListOf<TakenMedia>()
        val state = FlyoutActionsState(reports, this, OkHttpClient(), { opened += it }) { windows++ }
        val dir = tempDir()
        val photos = listOf("a.png", "b.png").map { dir.resolve(it).toFile().apply { writeBytes(PNG) } }

        state.drop(droppedFiles(photos))

        assertEquals<List<TakenMedia>>(photos.map { TakenMedia.Photo(it.absolutePath, inLine = true) }, opened)
        assertEquals(FlyoutPanel.Buttons, state.panel)
        assertEquals(1, windows)
    }

    @Test
    fun aDroppedPhotoIsConvertedWhileTheFlyoutShowsItIsBusy() = runBlocking {
        val state = FlyoutActionsState(reports, this, OkHttpClient(), {}) {}
        val photo = tempDir().resolve("a.bmp").toFile().apply { ImageIO.write(BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "bmp", this) }

        state.drop(droppedFiles(listOf(photo)))

        assertEquals<FlyoutPanel>(FlyoutPanel.Photo(downloading = true), state.panel)
        coroutineContext[Job]!!.children.toList().joinAll()
        assertIs<FlyoutPanel.Preview>(state.panel)
        Unit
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
