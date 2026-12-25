package app.fresence.desktop.ffmpeg

import app.fresence.desktop.APP_DIR
import app.fresence.desktop.AvifGrid
import app.fresence.desktop.avifGridFile
import app.fresence.desktop.avifItem
import app.fresence.desktop.userCacheDir
import org.bytedeco.ffmpeg.avcodec.AVCodec
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avcodec.AVPacketSideData
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVIOContext
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.swscale
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.PointerPointer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

private const val QUARTER_TURN = 90.0
private const val QUARTERS = 4
private const val BGR_BYTES = 3
private const val AV1_PHOTO_DECODER = "libaom-av1"
private const val MiB = 1024L * 1024

// Our clients post at most 2048 on the long side; 8192 and 24 MP leave room for a tiled camera AVIF from a phone and bound what a received photo can cost.
internal enum class PhotoLimit(val dimension: Int, val pixels: Long) {
    RECEIVED(8192, 24 * MiB),
    LOCAL(16384, 64 * MiB),
    ;

    fun check(width: Int, height: Int) {
        if (width !in 1..dimension || height !in 1..dimension || width.toLong() * height > pixels) throw IOException("photo_too_large")
    }
}

private class Tile(val x: Int, val y: Int)

private class Layout(val width: Int, val height: Int, val tiles: Map<Int, Tile>, val quarters: Int)

private fun scaled(size: Int, scale: Double) = maxOf(1, (size * scale).roundToInt())

// A phone keeps a HEIC photo as a grid of tiles next to a small thumbnail, and FFmpeg leaves putting the grid together to the caller.
// scaleFor gets the upright size and answers how much of it to keep: tiles are scaled while decoding, so a small request never holds the full canvas.
internal fun ffmpegPhoto(file: File, limit: PhotoLimit = PhotoLimit.RECEIVED, scaleFor: (Int, Int) -> Double = { _, _ -> 1.0 }): BufferedImage? {
    quietFfmpeg
    val context = AVFormatContext(null)
    if (avformat.avformat_open_input(context, file.path, null, null as AVDictionary?) < 0) throw IOException("ffmpeg could not open the photo")
    try {
        if (avformat.avformat_find_stream_info(context, null as PointerPointer<*>?) < 0) throw IOException("ffmpeg could not read the photo")
        val layout = layoutOf(context) ?: return null
        limit.check(layout.width, layout.height)
        val sideways = layout.quarters % 2 == 1
        val scale = (if (sideways) scaleFor(layout.height, layout.width) else scaleFor(layout.width, layout.height)).coerceIn(0.0, 1.0)
        val canvas = BufferedImage(scaled(layout.width, scale), scaled(layout.height, scale), BufferedImage.TYPE_INT_RGB)
        val graphics = canvas.createGraphics()
        val drawn = try {
            decodedTiles(context, layout, limit, scale) { placed -> graphics.drawImage(placed.image, placed.x, placed.y, null) }
        } finally {
            graphics.dispose()
        }
        if (drawn < layout.tiles.size) throw IOException("photo has ${layout.tiles.size - drawn} of ${layout.tiles.size} tiles missing")
        return canvas.turnedClockwise(layout.quarters)
    } finally {
        avformat.avformat_close_input(context)
    }
}

@Suppress("ktlint:standard:max-line-length")
private fun layoutOf(context: AVFormatContext): Layout? {
    val group = (0 until context.nb_stream_groups()).map { context.stream_groups(it) }
        .filter { it.type() == avformat.AV_STREAM_GROUP_PARAMS_TILE_GRID }
        .maxByOrNull { it.params_tile_grid().run { width().toLong() * height() } }
    if (group != null) {
        val grid = group.params_tile_grid()

        @Suppress("ktlint:standard:max-line-length")
        val tiles = (0 until grid.nb_tiles()).associate {
            group.streams(grid.offsets_idx(it)).index() to
                Tile(grid.offsets_horizontal(it) - grid.horizontal_offset(), grid.offsets_vertical(it) - grid.vertical_offset())
        }
        return Layout(grid.width(), grid.height(), tiles, quartersOf(grid.coded_side_data(), grid.nb_coded_side_data()))
    }
    val stream = (0 until context.nb_streams()).map { context.streams(it) }
        .filter { it.codecpar().codec_type() == avutil.AVMEDIA_TYPE_VIDEO }
        .maxByOrNull { it.codecpar().run { width().toLong() * height() } } ?: return null
    val parameters = stream.codecpar()
    return Layout(
        parameters.width(),
        parameters.height(),
        mapOf(stream.index() to Tile(0, 0)),
        quartersOf(parameters.coded_side_data(), parameters.nb_coded_side_data()),
    )
}

private fun quartersOf(sideData: AVPacketSideData?, count: Int): Int {
    val matrix = avcodec.av_packet_side_data_get(sideData, count, avcodec.AV_PKT_DATA_DISPLAYMATRIX)?.takeUnless { it.isNull } ?: return 0
    val counterclockwise = avutil.av_display_rotation_get(IntPointer(matrix.data()))
    if (counterclockwise.isNaN()) return 0
    return Math.floorMod((-counterclockwise / QUARTER_TURN).roundToInt(), QUARTERS)
}

private class DecodedTile(val image: BufferedImage, val x: Int, val y: Int)

private fun decodedTiles(context: AVFormatContext, layout: Layout, limit: PhotoLimit, scale: Double, draw: (DecodedTile) -> Unit): Int {
    val packet = avcodec.av_packet_alloc()
    var drawn = 0
    try {
        while (avformat.av_read_frame(context, packet) >= 0) {
            try {
                val tile = layout.tiles[packet.stream_index()] ?: continue
                draw(decoded(context.streams(packet.stream_index()).codecpar(), packet, tile, layout, limit, scale))
                drawn++
            } finally {
                avcodec.av_packet_unref(packet)
            }
        }
    } finally {
        avcodec.av_packet_free(packet)
    }
    return drawn
}

internal fun photoDecoder(codecId: Int): AVCodec? {
    val pinned = if (codecId == avcodec.AV_CODEC_ID_AV1) avcodec.avcodec_find_decoder_by_name(AV1_PHOTO_DECODER) else null
    return pinned ?: avcodec.avcodec_find_decoder(codecId)
}

private fun decoded(parameters: AVCodecParameters, packet: AVPacket, tile: Tile, layout: Layout, limit: PhotoLimit, scale: Double): DecodedTile {
    val codec = photoDecoder(parameters.codec_id()) ?: throw IOException("ffmpeg has no decoder for the photo")
    val decoder = avcodec.avcodec_alloc_context3(codec)
    val frame = avutil.av_frame_alloc()
    try {
        if (avcodec.avcodec_parameters_to_context(decoder, parameters) < 0 || avcodec.avcodec_open2(decoder, codec, null as AVDictionary?) < 0) {
            throw IOException("ffmpeg could not start the photo decoder")
        }
        avcodec.avcodec_send_packet(decoder, packet)
        avcodec.avcodec_send_packet(decoder, null as AVPacket?)
        if (avcodec.avcodec_receive_frame(decoder, frame) < 0) throw IOException("ffmpeg decoded no picture from the photo")
        limit.check(frame.width(), frame.height())
        val visibleWidth = (layout.width - tile.x).coerceIn(1, frame.width())
        val visibleHeight = (layout.height - tile.y).coerceIn(1, frame.height())
        frame.crop_right((frame.width() - visibleWidth).toLong()).crop_bottom((frame.height() - visibleHeight).toLong())
        if (avutil.av_frame_apply_cropping(frame, 0) < 0) throw IOException("ffmpeg could not crop the photo tile")
        val x = (tile.x * scale).roundToInt()
        val y = (tile.y * scale).roundToInt()
        val right = ((tile.x + visibleWidth) * scale).roundToInt()
        val bottom = ((tile.y + visibleHeight) * scale).roundToInt()
        return DecodedTile(frame.toImage(maxOf(1, right - x), maxOf(1, bottom - y)), x, y)
    } finally {
        avutil.av_frame_free(frame)
        avcodec.avcodec_free_context(decoder)
    }
}

@Suppress("ktlint:standard:max-line-length")
private fun AVFrame.toImage(targetWidth: Int, targetHeight: Int): BufferedImage {
    val bgr = avutil.av_frame_alloc()
    val scaler = swscale.sws_alloc_context()
    try {
        bgr.width(targetWidth).height(targetHeight).format(avutil.AV_PIX_FMT_BGR24)
        if (avutil.av_frame_get_buffer(bgr, 0) < 0 ||
            swscale.sws_scale_frame(scaler, bgr, this) < 0
        ) {
            throw IOException("ffmpeg could not convert the photo colors")
        }
        val image = BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_3BYTE_BGR)
        val pixels = (image.raster.dataBuffer as DataBufferByte).data
        val row = targetWidth * BGR_BYTES
        val data = bgr.data(0)
        for (y in 0 until targetHeight) data.position(y.toLong() * bgr.linesize(0)).get(pixels, y * row, row)
        return image
    } finally {
        swscale.sws_free_context(scaler)
        avutil.av_frame_free(bgr)
    }
}

private fun BufferedImage.turnedClockwise(quarters: Int): BufferedImage {
    if (quarters == 0) return this
    val sideways = quarters % 2 == 1
    val turned = BufferedImage(if (sideways) height else width, if (sideways) width else height, type)
    turned.createGraphics().apply {
        translate(turned.width / 2.0, turned.height / 2.0)
        rotate(Math.toRadians(QUARTER_TURN * quarters))
        translate(-width / 2.0, -height / 2.0)
        drawImage(this@turnedClockwise, 0, 0, null)
        dispose()
    }
    return turned
}

private const val AVIF_CRF = 20
private const val SRGB_PRIMARIES = avutil.AVCOL_PRI_BT709
private const val SRGB_TRANSFER = avutil.AVCOL_TRC_IEC61966_2_1
private const val SRGB_MATRIX = avutil.AVCOL_SPC_BT709
private const val SRGB_RANGE = avutil.AVCOL_RANGE_JPEG
private const val PHOTO_SCRATCH_DIR = "photo-scratch"

internal fun photoScratchDir(): File = userCacheDir().resolve(APP_DIR).resolve(PHOTO_SCRATCH_DIR).toFile()

internal fun photoScratchFile(): File = File.createTempFile("photo-", ".avif", photoScratchDir().apply { mkdirs() })

internal fun sweepPhotoScratch(dir: File = photoScratchDir()): Int =
    dir.listFiles { file -> file.isFile && file.name.startsWith("photo-") && file.name.endsWith(".avif") }
        .orEmpty()
        .count { it.delete() }

private fun Image.onWhite(): Image = Surface.makeRasterN32Premul(width, height).use { surface ->
    surface.canvas.clear(Color.WHITE)
    surface.canvas.drawImage(this, 0f, 0f)
    surface.makeImageSnapshot()
}

internal fun ffmpegAvif(image: Image, workFile: () -> File = ::photoScratchFile): ByteArray {
    val grid = AvifGrid(image.width, image.height)
    if (grid.single) return ffmpegAvifItem(image, workFile())
    val tiles = image.onWhite().use { flat ->
        (0 until grid.rows).flatMap { row ->
            (0 until grid.columns).map { column ->
                Surface.makeRasterN32Premul(grid.tileWidth, grid.tileHeight).use { surface ->
                    surface.canvas.clear(Color.WHITE)
                    surface.canvas.drawImage(flat, -column * grid.tileWidth.toFloat(), -row * grid.tileHeight.toFloat())
                    surface.makeImageSnapshot().use { avifItem(ffmpegAvifItem(it, workFile())) }
                }
            }
        }
    }
    return avifGridFile(grid, tiles)
}

// JavaCV rounds odd widths up and rescales the height; AVIF must keep the upright photo's exact size.
private fun ffmpegAvifItem(image: Image, target: File): ByteArray {
    quietFfmpeg
    val codec = avcodec.avcodec_find_encoder_by_name("libaom-av1") ?: throw IOException("photo_encoder_missing")
    val output = AVFormatContext(null)
    val encoder = avcodec.avcodec_alloc_context3(codec)
    val bgra = avutil.av_frame_alloc()
    val yuv = avutil.av_frame_alloc()
    val scaler = swscale.sws_alloc_context()
    val packet = avcodec.av_packet_alloc()
    val options = AVDictionary(null)
    val io = AVIOContext(null)
    try {
        if (avformat.avformat_alloc_output_context2(output, null, "avif", target.path) < 0) throw IOException("photo_muxer_failed")
        encoder.width(image.width).height(image.height).pix_fmt(avutil.AV_PIX_FMT_YUV420P).bit_rate(0)
        encoder.color_primaries(SRGB_PRIMARIES).color_trc(SRGB_TRANSFER).colorspace(SRGB_MATRIX).color_range(SRGB_RANGE)
        encoder.time_base().num(1).den(1)
        if (output.oformat().flags() and avformat.AVFMT_GLOBALHEADER != 0) encoder.flags(encoder.flags() or avcodec.AV_CODEC_FLAG_GLOBAL_HEADER)
        avutil.av_dict_set(options, "still-picture", "1", 0)
        avutil.av_dict_set(options, "crf", AVIF_CRF.toString(), 0)
        avutil.av_dict_set(options, "cpu-used", "6", 0)
        if (avcodec.avcodec_open2(encoder, codec, options) < 0) throw IOException("photo_encoder_failed")
        val stream = avformat.avformat_new_stream(output, null) ?: throw IOException("photo_stream_failed")
        stream.time_base().num(1).den(1)
        if (avcodec.avcodec_parameters_from_context(stream.codecpar(), encoder) < 0) throw IOException("photo_stream_failed")
        if (avformat.avio_open(io, target.path, avformat.AVIO_FLAG_WRITE) < 0) throw IOException("photo_output_failed")
        output.pb(io)
        if (avformat.avformat_write_header(output, null as AVDictionary?) < 0) throw IOException("photo_header_failed")
        bgra.width(image.width).height(image.height).format(avutil.AV_PIX_FMT_BGRA)
        yuv.width(image.width).height(image.height).format(avutil.AV_PIX_FMT_YUV420P).pts(0)
        yuv.color_primaries(SRGB_PRIMARIES).color_trc(SRGB_TRANSFER).colorspace(SRGB_MATRIX).color_range(SRGB_RANGE)
        if (avutil.av_frame_get_buffer(bgra, 0) < 0 || avutil.av_frame_get_buffer(yuv, 0) < 0) throw IOException("photo_pixels_failed")
        image.onWhite().use { flat -> Bitmap.makeFromImage(flat) }.use { bitmap ->
            val pixels = bitmap.readPixels() ?: throw IOException("photo_pixels_unreadable")
            val data = bgra.data(0)
            for (y in 0 until image.height) data.position(y.toLong() * bgra.linesize(0)).put(pixels, y * bitmap.rowBytes, image.width * 4)
            data.position(0)
        }
        if (swscale.sws_scale_frame(scaler, yuv, bgra) < 0) throw IOException("photo_colors_failed")
        yuv.pts(0)
        if (avcodec.avcodec_send_frame(encoder, yuv) < 0 || avcodec.avcodec_send_frame(encoder, null as AVFrame?) < 0) throw IOException("photo_encode_failed")
        if (avcodec.avcodec_receive_packet(encoder, packet) < 0) throw IOException("photo_encode_empty")
        packet.stream_index(stream.index())
        if (avformat.av_interleaved_write_frame(output, packet) < 0 || avformat.av_write_trailer(output) < 0) throw IOException("photo_write_failed")
        avformat.avio_closep(io)
        output.pb(null)
        return target.readBytes()
    } finally {
        if (!io.isNull) avformat.avio_closep(io)
        avutil.av_dict_free(options)
        avcodec.av_packet_free(packet)
        swscale.sws_free_context(scaler)
        avutil.av_frame_free(bgra)
        avutil.av_frame_free(yuv)
        avcodec.avcodec_free_context(encoder)
        if (!output.isNull) avformat.avformat_free_context(output)
        target.delete()
    }
}

internal fun BufferedImage.toSkiaBitmap(): Bitmap {
    val colors = getRGB(0, 0, width, height, null, 0, width)
    val pixels = ByteArray(colors.size * 4)
    colors.forEachIndexed { index, color ->
        pixels[index * 4] = color.toByte()
        pixels[index * 4 + 1] = (color ushr 8).toByte()
        pixels[index * 4 + 2] = (color ushr 16).toByte()
        pixels[index * 4 + 3] = 0xFF.toByte()
    }
    return Bitmap().apply {
        allocPixels(ImageInfo(this@toSkiaBitmap.width, this@toSkiaBitmap.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))
        installPixels(pixels)
    }
}
