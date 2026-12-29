package app.fresence.desktop

import app.fresence.desktop.ffmpeg.PhotoLimit
import app.fresence.desktop.ffmpeg.ffmpegPhoto
import app.fresence.desktop.ffmpeg.image
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

private const val JPEG_QUALITY = 0.92f
private val IMAGEIO_EXTENSIONS = setOf("tif", "tiff", "bmp")
private val FFMPEG_EXTENSIONS = setOf("heic", "heif", "avif")
internal val CONVERTED_EXTENSIONS = IMAGEIO_EXTENSIONS + FFMPEG_EXTENSIONS + "dng"

internal fun needsConversion(file: File): Boolean = file.extension.lowercase() in CONVERTED_EXTENSIONS && file.isFile && !isPhoto(file)

// The agent takes JPEG, PNG and WebP; a photo in another format goes as a JPEG copy.
internal fun convertedPhoto(file: File): File? {
    if (!file.isFile) return null
    val jpeg = when (file.extension.lowercase()) {
        "dng" -> dngPreview(file)
        in IMAGEIO_EXTENSIONS -> ImageIO.read(file)?.let(::jpegOf)
        in FFMPEG_EXTENSIONS -> ffmpegPhoto(file, PhotoLimit.LOCAL)?.let(::jpegOf)
        else -> null
    } ?: return null
    return File.createTempFile("fresence-drop-", ".jpg").apply {
        deleteOnExit()
        writeBytes(jpeg)
    }
}

private fun jpegOf(image: BufferedImage): ByteArray {
    val opaque = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().apply {
            drawImage(image, 0, 0, Color.WHITE, null)
            dispose()
        }
    }
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    val params = writer.defaultWriteParam.apply {
        compressionMode = ImageWriteParam.MODE_EXPLICIT
        compressionQuality = JPEG_QUALITY
    }
    return ByteArrayOutputStream().also { out ->
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(opaque, null, null), params)
        }
        writer.dispose()
    }.toByteArray()
}
