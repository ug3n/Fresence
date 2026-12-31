package app.fresence.desktop

import app.fresence.desktop.tileagent.PICTURE_MAX_SIDE
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.jetbrains.skia.Image
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipboardPhotoTest {
    @Test
    fun aCopiedPictureOverTheLimitIsMadeSmaller() {
        val path = photoOf(contents(DataFlavor.imageFlavor to BufferedImage(4000, 1000, BufferedImage.TYPE_INT_RGB)))!!
        val image = Image.makeFromEncoded(pictureBytes(File(path), atMost = 100)!!)
        assertEquals(PICTURE_MAX_SIDE to PICTURE_MAX_SIDE / 4, image.width to image.height)
    }

    @Test
    fun aChosenFileOverTheLimitIsNotRead() {
        val photo = Files.createTempFile("fresence-clipboard-", ".png").toFile().apply { writeBytes(PNG) }
        assertNull(pictureBytes(photo, atMost = PNG.size - 1))
        assertEquals(PNG.toList(), pictureBytes(photo, atMost = PNG.size)?.toList())
    }

    @Test
    fun aCopiedPictureCutShortByTheJdkIsPastedWhole() {
        val whole = PNG + ByteArray(JDK_SELECTION_BYTES)
        val clipboard = clipboardOf(PNG_STREAM to whole.copyOf(JDK_SELECTION_BYTES))
        val path = photoOf(OnDemandContents(clipboard) { type -> whole.takeIf { type == "image/png" } })
        assertContentEquals(whole, File(path!!).readBytes())
    }

    @Test
    fun aPictureTheOwnerDoesNotHandOverIsNotPastedCutShort() {
        val clipboard = clipboardOf(PNG_STREAM to PNG)
        assertFailsWith<IOException> { photoOf(OnDemandContents(clipboard) { null }) }
    }

    @Test
    fun aDraggedPictureCutShortByTheJdkIsNotTaken() {
        val cut = (PNG + ByteArray(JDK_SELECTION_BYTES)).copyOf(JDK_SELECTION_BYTES)
        val named = DataFlavor("application/octet-stream;class=java.io.InputStream;name=\"poster.png\"")
        assertFailsWith<IOException> { photoOf(contents(PNG_STREAM to cut.inputStream())) }
        assertFailsWith<IOException> { photoOf(contents(named to cut.inputStream())) }
    }

    @Test
    fun aCopiedWebpWithoutADecodedImageIsPasted() {
        val webp = DataFlavor("image/webp;class=java.io.InputStream")
        val contents = OnDemandContents(clipboardOf(webp to WEBP))
        assertTrue(fieldTakes(contents))
        assertContentEquals(WEBP, File(photoOf(contents)!!).readBytes())
    }

    @Test
    fun aCopiedBmpIsPastedAsAPictureTheAgentTakes() {
        val bmp = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB), "bmp", it) }.toByteArray()
        val path = photoOf(contents(DataFlavor("image/bmp;class=java.io.InputStream") to bmp.inputStream()))
        assertTrue(isPhoto(File(path!!)))
    }

    @Test
    fun savesACopiedScreenshotAsPng() {
        val path = photoOf(contents(DataFlavor.imageFlavor to BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB)))
        val saved = ImageIO.read(File(path!!))
        assertEquals(40 to 30, saved.width to saved.height)
    }

    @Test
    fun sendsACopiedPictureFileAsIs() {
        val dir = tempDir("fresence-clipboard").toFile()
        val notes = File(dir, "notes.txt").apply { writeText("") }
        val photo = File(dir, "cat.JPG").apply { writeBytes(JPEG) }
        assertEquals(photo.absolutePath, photoOf(contents(DataFlavor.javaFileListFlavor to listOf(notes, photo))))
    }

    @Test
    fun sendsACopiedWebpFile() {
        val photo = Files.createTempFile("fresence-clipboard-", ".webp").toFile().apply { writeBytes(WEBP) }
        assertEquals(photo.absolutePath, photoOf(contents(DataFlavor.javaFileListFlavor to listOf(photo))))
    }

    @Test
    fun aSharedClipIsCopiedAsAFileToPaste() {
        val clip = Files.createTempFile("fresence-share-", ".mp4").toFile()
        assertEquals(listOf(clip), copiedFiles(FileSelection(clip)))
    }

    @Test
    fun takesAPictureDraggedFromAWaylandFileManager() {
        val photo = Files.createTempFile("fresence-drop-", ".png").toFile().apply { writeBytes(PNG) }
        val uriList = DataFlavor("text/uri-list;class=java.lang.String")
        assertEquals(photo.absolutePath, photoOf(contents(uriList to "# dolphin\r\n${photo.toURI()}\r\n\u0000")))
    }

    @Test
    fun savesAPictureDraggedFromABrowser() {
        val stream = DataFlavor("application/octet-stream; name=unnamed.png; class=java.io.InputStream")
        val path = photoOf(contents(stream to PNG.inputStream()))
        assertEquals(PNG.toList(), File(path!!).readBytes().toList())
        assertEquals("png", File(path).extension)
    }

    @Test
    fun refusesTextDraggedUnderAPictureName() {
        val dir = tempDir("fresence-clipboard").toFile()
        val renamed = File(dir, "notes.png").apply { writeText("unsynced/app/render/meeting/") }
        val stream = DataFlavor("application/octet-stream; name=unnamed.jpg; class=java.io.InputStream")
        assertNull(photoOf(contents(DataFlavor.javaFileListFlavor to listOf(renamed), stream to "keep-open/compare.png".byteInputStream())))
    }

    @Test
    fun followsAPictureDraggedFromChromiumOnWindows() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/cat.jpg") { exchange ->
                exchange.sendResponseHeaders(200, JPEG.size.toLong())
                exchange.responseBody.use { it.write(JPEG) }
            }
            start()
        }
        try {
            val picture = "http://127.0.0.1:${server.address.port}/cat.jpg?w=1&amp;h=2"
            val dragged = contents(
                DataFlavor.javaFileListFlavor to NoNativeData,
                DataFlavor("text/html;class=java.lang.String") to """<a href="https://example.com/page"><img alt="" src="$picture"></a>""",
                DataFlavor("text/uri-list;class=java.lang.String") to "https://example.com/page",
            )
            assertNull(photoOf(dragged))
            val links = imageLinks(dragged)
            assertEquals(URI(picture.replace("&amp;", "&")), links.first())
            val saved = downloadPhoto(links, OkHttpClient())!!
            assertEquals(JPEG.toList(), saved.readBytes().toList())
            assertEquals("jpg", saved.extension)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun decodesAPictureDraggedAsADataLink() {
        val link = "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG)
        val links = imageLinks(contents(DataFlavor("text/html;class=java.lang.String") to "<IMG SRC='$link'>"))
        assertEquals("png", downloadPhoto(links, OkHttpClient())!!.extension)
    }

    @Test
    fun skipsALinkedPageThatIsNotAPicture() {
        assertNull(downloadPhoto(listOf(URI("data:text/plain;base64," + Base64.getEncoder().encodeToString("hi".toByteArray()))), OkHttpClient()))
    }

    @Test
    fun reportsALinkThatCouldNotBeFetched() {
        assertFailsWith<IOException> { downloadPhoto(listOf(URI("data:image/png,not-base64")), OkHttpClient()) }
    }

    @Test
    fun findsNothingInCopiedText() {
        assertNull(photoOf(StringSelection("/home/me/cat.jpg")))
    }

    @Test
    fun sendsTheLargestPreviewOfADroppedDng() {
        val small = jpegOf(32, 24)
        val large = jpegOf(320, 240)
        val raw = JPEG + ByteArray(large.size * 2)
        val photo = Files.createTempFile("fresence-drop-", ".DNG").toFile().apply {
            writeBytes(dng(PHOTOMETRIC_YCBCR to small, PHOTOMETRIC_CFA to raw, PHOTOMETRIC_YCBCR to large))
        }
        val sent = ImageIO.read(convertedPhoto(photo)!!)
        assertEquals(320 to 240, sent.width to sent.height)
    }

    @Test
    fun findsNothingInADngWithoutAPreview() {
        val photo = Files.createTempFile("fresence-drop-", ".dng").toFile().apply { writeBytes(dng(PHOTOMETRIC_CFA to JPEG)) }
        assertNull(convertedPhoto(photo))
    }

    private fun clipboardOf(picture: Pair<DataFlavor, ByteArray>) = Clipboard("test").apply {
        setContents(
            object : Transferable {
                override fun getTransferDataFlavors() = arrayOf(picture.first)
                override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == picture.first
                override fun getTransferData(flavor: DataFlavor): Any = picture.second.inputStream()
            },
            null,
        )
    }

    private fun jpegOf(width: Int, height: Int) =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()

    private fun dng(vararg strips: Pair<Int, ByteArray>): ByteArray {
        val subIfds = 38
        val subIfd = { index: Int -> subIfds + 4 * strips.size + SUB_IFD_SIZE * index }
        val firstStrip = subIfd(strips.size)
        val out = ByteBuffer.allocate(firstStrip + strips.sumOf { it.second.size }).order(ByteOrder.LITTLE_ENDIAN)
        out.put("II".toByteArray()).putShort(42).putInt(8)
        out.putShort(2).entry(259, 3, 1, 1).entry(330, 4, strips.size, if (strips.size == 1) subIfd(0) else subIfds).putInt(0)
        var strip = firstStrip
        strips.indices.forEach { out.putInt(subIfd(it)) }
        strips.forEach { (photometric, bytes) ->
            out.putShort(4).entry(259, 3, 1, 7).entry(262, 3, 1, photometric).entry(273, 4, 1, strip).entry(279, 4, 1, bytes.size).putInt(0)
            strip += bytes.size
        }
        strips.forEach { out.put(it.second) }
        return out.array()
    }

    private fun ByteBuffer.entry(tag: Int, type: Int, count: Int, value: Int): ByteBuffer =
        putShort(tag.toShort()).putShort(type.toShort()).putInt(count).putInt(value)

    private companion object {
        const val SUB_IFD_SIZE = 2 + 4 * 12 + 4
        const val JDK_SELECTION_BYTES = 4_000_000
        val PNG_STREAM = DataFlavor("image/png;class=java.io.InputStream")
        const val PHOTOMETRIC_YCBCR = 6
        const val PHOTOMETRIC_CFA = 32803
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val WEBP = "RIFF\u001c\u0000\u0000\u0000WEBPVP8L".toByteArray(Charsets.ISO_8859_1)
        val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
    }

    private object NoNativeData

    private fun contents(vararg data: Pair<DataFlavor, Any>) = object : Transferable {
        override fun getTransferDataFlavors() = data.map { it.first }.toTypedArray()
        override fun isDataFlavorSupported(flavor: DataFlavor) = data.any { it.first == flavor }
        override fun getTransferData(flavor: DataFlavor): Any {
            val value = data.first { it.first == flavor }.second
            if (value === NoNativeData) throw IOException("no native data was transferred")
            return value
        }
    }
}
