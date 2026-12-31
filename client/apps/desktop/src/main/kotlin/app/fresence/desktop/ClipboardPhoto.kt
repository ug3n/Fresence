package app.fresence.desktop

import app.fresence.client.runtime.PhotoEncoding
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.linux.x11Selection
import app.fresence.desktop.tileagent.PICTURE_MAX_SIDE
import app.fresence.desktop.tileagent.PICTURE_QUALITY
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64
import javax.imageio.ImageIO
import javax.swing.ImageIcon
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

private const val PASTED_PREFIX = "fresence-paste-"

private val PICTURE_TYPES = listOf("png", "jpeg", "webp", "gif", "bmp", "tiff", "avif", "heif", "heic").map { "image/$it" }

// sun.awt.X11.XSelection.MAX_LENGTH: the JDK reads that many 32-bit words of a clipboard or a drag and drops the rest.
private const val X11_SELECTION_CAP = 4_000_000

internal fun clipboardContents(): Transferable? {
    val toolkit = Toolkit.getDefaultToolkit()
    val onX11 = toolkit.javaClass.name == "sun.awt.X11.XToolkit"
    return OnDemandContents(toolkit.systemClipboard, if (onX11) ({ x11Selection(it) }) else null)
}

// Clipboard.getContents fetches every format at once, so a copied picture would hold up a paste that only needs the text.
internal class OnDemandContents(private val clipboard: Clipboard, private val selection: ((type: String) -> ByteArray?)? = null) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = clipboard.availableDataFlavors

    override fun isDataFlavorSupported(flavor: DataFlavor) = clipboard.isDataFlavorAvailable(flavor)

    // The JDK would cut a picture short on X11, so there it is never asked for one.
    override fun getTransferData(flavor: DataFlavor): Any {
        val type = "${flavor.primaryType}/${flavor.subType}"
        if (selection == null || type !in PICTURE_TYPES || !flavor.isRepresentationClassInputStream) return clipboard.getData(flavor)
        return selection.invoke(type)?.inputStream() ?: throw IOException("the clipboard owner did not hand over $type")
    }
}

internal fun copyToClipboard(image: Image) = Toolkit.getDefaultToolkit().systemClipboard.setContents(ImageSelection(image), null)

internal fun copyToClipboard(file: File) = Toolkit.getDefaultToolkit().systemClipboard.setContents(FileSelection(file), null)

internal class FileSelection(private val file: File) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor

    override fun getTransferData(flavor: DataFlavor): Any {
        if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
        return listOf(file)
    }
}

private class ImageSelection(private val image: Image) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor

    override fun getTransferData(flavor: DataFlavor): Any {
        if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
        return image
    }
}

// A copied file is sent as is; a copied picture, such as a screenshot, is saved to a file first.
internal fun photoOf(contents: Transferable): String? {
    val files = copiedFiles(contents)
    files.firstOrNull(::isPhoto)?.let { return it.absolutePath }
    draggedImage(contents)?.let { return it.absolutePath }
    encodedPicture(contents)?.let { return it.absolutePath }
    if (!contents.isDataFlavorSupported(DataFlavor.imageFlavor)) return null
    return pastedPng(contents.getTransferData(DataFlavor.imageFlavor) as Image).absolutePath
}

private fun pictureFlavor(contents: Transferable): DataFlavor? {
    val streams = contents.transferDataFlavors.filter { it.isRepresentationClassInputStream }
    return PICTURE_TYPES.firstNotNullOfOrNull { type -> streams.firstOrNull { it.isMimeTypeEqual(type) } }
}

private fun pictureStream(contents: Transferable, flavor: DataFlavor): ByteArray {
    val bytes = (contents.getTransferData(flavor) as InputStream).use(InputStream::readBytes)
    if (bytes.size == X11_SELECTION_CAP) throw IOException("picture cut at the X11 selection limit")
    return bytes
}

// The bytes as they were copied: AWT cannot decode WebP, AVIF or HEIF into an image.
private fun encodedPicture(contents: Transferable): File? {
    val flavor = pictureFlavor(contents) ?: return null
    val bytes = pictureStream(contents, flavor)
    photoExtension(bytes)?.let { return pastedFile(it, bytes) }
    val source = pastedFile(flavor.subType, bytes)
    return ImageIO.read(source)?.let(::pastedPng) ?: convertedPhoto(source)
}

private fun pastedFile(extension: String, bytes: ByteArray): File = File.createTempFile(PASTED_PREFIX, ".$extension").apply {
    deleteOnExit()
    writeBytes(bytes)
}

private fun pastedPng(image: Image): File {
    val file = File.createTempFile(PASTED_PREFIX, ".png").apply { deleteOnExit() }
    ImageIO.write(image.toBuffered(), "png", file)
    return file
}

internal fun pictureBytes(file: File, atMost: Int): ByteArray? = when {
    file.length() <= atMost -> file.readBytes()
    file.name.startsWith(PASTED_PREFIX) -> SkiaPhotoEncoder.encode(file.readBytes(), PICTURE_MAX_SIDE, PICTURE_QUALITY, PhotoEncoding.WEBP)
    else -> null
}

internal fun mediaOf(contents: Transferable): TakenMedia? {
    photoOf(contents)?.let { return TakenMedia.Photo(it) }
    return copiedFiles(contents).firstOrNull(::isVideo)?.let { TakenMedia.Video(it.absolutePath) }
}

internal fun fieldTakes(contents: Transferable): Boolean = copiedFiles(contents).isNotEmpty() ||
    !contents.isDataFlavorSupported(DataFlavor.stringFlavor) &&
    (contents.isDataFlavorSupported(DataFlavor.imageFlavor) || pictureFlavor(contents) != null)

// Several files are a line: each gets its turn, and one that cannot be added says so in its own.
internal fun mediaLineOf(contents: Transferable): List<TakenMedia> {
    val files = copiedFiles(contents)
    if (files.size > 1) {
        val line = files.map { fileMedia(it, inLine = true) }
        if (line.any { it !is TakenMedia.Rejected }) return line
    }
    return listOfNotNull(mediaOf(contents))
}

internal fun fileMedia(file: File, inLine: Boolean): TakenMedia = try {
    val photo = if (isPhoto(file)) file else convertedPhoto(file)
    when {
        photo != null -> TakenMedia.Photo(photo.absolutePath, inLine)
        isVideo(file) -> TakenMedia.Video(file.absolutePath, inLine)
        else -> unaddable(file, null)
    }
} catch (e: Exception) {
    unaddable(file, e)
}

private fun unaddable(file: File, cause: Exception?): TakenMedia {
    ProcessLog.info("window_line_not_media", "extensions" to file.extension, cause = cause)
    return TakenMedia.Rejected(Res.string.flyout_drop_not_photo)
}

// Read from the drag before the drop. Whatever the platform does not tell yet stays offered.
internal fun mayAdd(contents: Transferable): Boolean = try {
    val files = copiedFiles(contents)
    if (files.isNotEmpty()) {
        files.any(::looksAddable)
    } else {
        contents.transferDataFlavors.any(::mayCarryMedia) || imageLinks(contents).isNotEmpty()
    }
} catch (_: Exception) {
    true
}

private fun looksAddable(file: File): Boolean {
    val extension = file.extension.lowercase()
    return file.isFile && (extension in PHOTO_EXTENSIONS + CONVERTED_EXTENSIONS + CLIP_SOURCE_EXTENSIONS || isPhoto(file))
}

private fun mayCarryMedia(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor ||
    flavor == DataFlavor.javaFileListFlavor ||
    flavor.isMimeTypeEqual("application/octet-stream") && flavor.getParameter("name") != null

internal fun pickedMedia(file: File): TakenMedia = when {
    isPhoto(file) -> TakenMedia.Photo(file.absolutePath)
    file.extension.lowercase() in CLIP_SOURCE_EXTENSIONS -> TakenMedia.Video(file.absolutePath)
    else -> {
        ProcessLog.info("desktop_pick_not_media", "extensions" to file.extension)
        TakenMedia.Rejected(Res.string.flyout_drop_not_photo)
    }
}

internal val CLIP_SOURCE_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "mkv", "avi", "3gp", "gif")

private fun isVideo(file: File) = file.isFile && file.extension.lowercase() in CLIP_SOURCE_EXTENSIONS

internal fun mimeTypes(contents: Transferable): List<String> = contents.transferDataFlavors.map { "${it.primaryType}/${it.subType}" }.distinct()

// The agent takes JPEG, PNG and WebP, and a drag into XWayland may carry the clipboard under a picture's name.
private val PHOTO_SIGNATURES = mapOf("jpg" to "ffd8ff", "png" to "89504e47", "webp" to "52494646.{8}57454250")
    .mapValues { Regex("^${it.value}") }
private const val PHOTO_HEAD_BYTES = 12
private val LINK_TIMEOUT = 10.seconds
private const val LINKED_PHOTO_MAX_BYTES = 32 shl 20
private val IMG_SRC = Regex("""<img\b[^>]*?\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
private val LINK_SCHEMES = setOf("http", "https", "data")

private fun photoExtension(head: ByteArray): String? {
    val hex = head.take(PHOTO_HEAD_BYTES).joinToString("") { "%02x".format(it) }
    return PHOTO_SIGNATURES.entries.firstOrNull { it.value.containsMatchIn(hex) }?.key
}

internal fun isPhoto(head: ByteArray) = photoExtension(head) != null

internal fun isPhoto(file: File) = file.isFile && file.inputStream().use { isPhoto(it.readNBytes(PHOTO_HEAD_BYTES)) }

// A drag from a Wayland file manager reaches XWayland as text/uri-list, which AWT does not always turn into a file list.
internal fun copiedFiles(contents: Transferable): List<File> {
    val listed = if (contents.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
        // Chromium on Windows lists a file for a picture dragged from a page, but has none to hand over.
        try {
            (contents.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
        } catch (_: IOException) {
            emptyList()
        }
    } else {
        emptyList()
    }
    val uris = contents.transferDataFlavors
        .filter { it.isMimeTypeEqual("text/uri-list") && it.representationClass == String::class.java }
        .flatMap { filesOf(contents.getTransferData(it) as String) }
    return listed.ifEmpty { uris }
}

private fun filesOf(uriList: String): List<File> = uriList.lineSequence()
    .map { line -> line.trim { it.isWhitespace() || it == '\u0000' } }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .mapNotNull { line -> runCatching { File(URI(line)) }.getOrNull() }
    .toList()

// A browser drags a picture from a page as a byte stream named after it.
private fun draggedImage(contents: Transferable): File? {
    val flavor = contents.transferDataFlavors.firstOrNull { flavor ->
        flavor.isMimeTypeEqual("application/octet-stream") && flavor.isRepresentationClassInputStream && flavor.getParameter("name") != null
    } ?: return null
    val bytes = pictureStream(contents, flavor)
    if (!isPhoto(bytes)) return null
    return File.createTempFile("fresence-drop-", "." + File(flavor.getParameter("name")).extension).apply {
        deleteOnExit()
        writeBytes(bytes)
    }
}

// A picture dragged from a browser page may come only as its address: in the page markup and as a link.
internal fun imageLinks(contents: Transferable): List<URI> {
    val sources = textsOf(contents, "text/html").flatMap { html -> IMG_SRC.findAll(html).map { it.groupValues[1].replace("&amp;", "&") } }
    val listed = textsOf(contents, "text/uri-list").flatMap { it.lineSequence() }.map { it.trim { c -> c.isWhitespace() || c == '\u0000' } }
    return (sources + listed)
        .mapNotNull { runCatching { URI(it) }.getOrNull() }
        .filter { it.scheme?.lowercase() in LINK_SCHEMES }
        .distinct()
        .toList()
}

private fun textsOf(contents: Transferable, mimeType: String): Sequence<String> = contents.transferDataFlavors.asSequence()
    .filter { it.isMimeTypeEqual(mimeType) && it.representationClass == String::class.java }
    .map { contents.getTransferData(it) as String }
    .distinct()

// Null when every link answered with something other than a picture; the last failure when none answered.
internal fun downloadPhoto(links: List<URI>, http: OkHttpClient): File? {
    val client = http.newBuilder().connectTimeout(LINK_TIMEOUT.toJavaDuration()).readTimeout(LINK_TIMEOUT.toJavaDuration()).build()
    var failure: Exception? = null
    for (link in links) {
        val bytes = try {
            fetch(link, client)
        } catch (e: IOException) {
            failure = e
            continue
        }
        val extension = photoExtension(bytes) ?: continue
        return File.createTempFile("fresence-drop-", ".$extension").apply {
            deleteOnExit()
            writeBytes(bytes)
        }
    }
    if (failure != null) throw failure
    return null
}

private fun fetch(link: URI, http: OkHttpClient): ByteArray {
    if (link.scheme.equals("data", ignoreCase = true)) {
        val (meta, payload) = link.schemeSpecificPart.split(',', limit = 2).takeIf { it.size == 2 } ?: throw IOException("data link without payload")
        if (!meta.endsWith(";base64", ignoreCase = true)) throw IOException("data link is not base64")
        return try {
            Base64.getMimeDecoder().decode(payload)
        } catch (e: IllegalArgumentException) {
            throw IOException("data link is not base64", e)
        }
    }
    val url = link.toString().toHttpUrlOrNull() ?: throw IOException("link is not a web address")
    http.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (response.code != HttpURLConnection.HTTP_OK) throw IOException("http ${response.code}")
        val bytes = response.body.byteStream().readNBytes(LINKED_PHOTO_MAX_BYTES + 1)
        if (bytes.size > LINKED_PHOTO_MAX_BYTES) throw IOException("picture is over ${LINKED_PHOTO_MAX_BYTES shr 20} MB")
        return bytes
    }
}

private fun Image.toBuffered(): BufferedImage {
    if (this is BufferedImage) return this
    val loaded = ImageIcon(this).image
    return BufferedImage(loaded.getWidth(null), loaded.getHeight(null), BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().apply {
            drawImage(loaded, 0, 0, null)
            dispose()
        }
    }
}
