package app.fresence.desktop

import app.fresence.desktop.ffmpeg.ffmpegPhoto
import app.fresence.desktop.ffmpeg.photoScratchFile
import app.fresence.desktop.ffmpeg.toSkiaBitmap
import app.fresence.model.photoFormat
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.pxOrElse
import fresence.content.v1.PhotoMime
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.sink
import java.io.File
import java.io.IOException

private const val BRANDS_BYTES = 64L

private fun BufferedSource.declaresAvif(): Boolean {
    val head = peek().use {
        it.request(BRANDS_BYTES)
        it.buffer.snapshot()
    }
    return head.substring(0, minOf(head.size, BRANDS_BYTES.toInt())).indexOf("avif".encodeUtf8()) >= 0
}

internal class AvifDecoder(private val source: ImageSource, private val options: Options, private val copy: () -> File = ::photoScratchFile) : Decoder {
    override suspend fun decode(): DecodeResult {
        val inPlace = source.takeIf { it.fileSystem === FileSystem.SYSTEM }?.fileOrNull()?.toFile()
        val file = inPlace ?: copy()
        try {
            if (inPlace == null) source.source().use { input -> file.outputStream().use { input.readAll(it.sink()) } }
            var multiplier = 1.0
            val decoded = ffmpegPhoto(file) { width, height ->
                multiplier = DecodeUtils.computeSizeMultiplier(
                    width,
                    height,
                    options.size.width.pxOrElse { width },
                    options.size.height.pxOrElse { height },
                    options.scale,
                    options.maxBitmapSize,
                ).coerceAtMost(1.0)
                multiplier
            }?.toSkiaBitmap() ?: throw IOException("photo_unreadable")
            return DecodeResult(decoded.asImage(), isSampled = multiplier < 1.0)
        } finally {
            if (inPlace == null) file.delete()
        }
    }

    class Factory(private val copy: () -> File = ::photoScratchFile) : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
            val source = result.source.source()
            if (!source.rangeEquals(4, "ftyp".encodeUtf8()) || !source.declaresAvif()) return null
            val header = source.peek().use { it.readByteArray() }
            return if (photoFormat(header)?.mime == PhotoMime.PHOTO_MIME_AVIF) AvifDecoder(result.source, options, copy) else null
        }
    }
}
