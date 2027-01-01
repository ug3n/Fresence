package app.fresence.desktop

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.ffmpeg.ffmpegAvif
import app.fresence.desktop.ffmpeg.ffmpegPhoto
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.ffmpeg.photoDecoder
import app.fresence.desktop.ffmpeg.photoScratchFile
import app.fresence.desktop.ffmpeg.quietFfmpeg
import app.fresence.desktop.ffmpeg.sweepPhotoScratch
import app.fresence.desktop.steam.stale
import app.fresence.model.Agent
import app.fresence.model.MediaBytes
import app.fresence.model.MediaId
import app.fresence.model.MediaRef
import app.fresence.model.photoFormat
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.size.Scale
import fresence.media.v1.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okio.Buffer
import okio.ByteString
import okio.FileSystem
import okio.ForwardingSource
import okio.buffer
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacpp.PointerPointer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val MIB = 1024L * 1024

class AvifDecoderTest {
    @AfterTest
    fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test
    fun anAvifPhotoCanBeCopiedFromTheViewer() {
        val file = File.createTempFile("fresence-avif-share-test-", ".avif")
        try {
            file.writeBytes(javaClass.getResourceAsStream("/photos/halves.avif")!!.use { it.readBytes() })
            val image = assertNotNull(decodedImage(file))
            assertEquals(1100 to 700, image.width to image.height)
        } finally {
            file.delete()
        }
    }

    @Test
    fun aPhoneAvifMadeOfTilesShowsWhole() {
        val file = File.createTempFile("fresence-avif-grid-test-", ".avif")
        try {
            file.writeBytes(javaClass.getResourceAsStream("/photos/phone-grid.avif")!!.use { it.readBytes() })
            val image = assertNotNull(decodedImage(file))
            assertEquals(2048 to 1365, image.width to image.height)
        } finally {
            file.delete()
        }
    }

    @Test
    fun anOwnAvifPostHasAThumbnailInThePostsMenu() = runBlocking {
        val halves = javaClass.getResourceAsStream("/photos/halves.avif")!!.use { it.readBytes() }
        val sample = SampleAgent(DemoClock(Instant.parse("2026-10-12T12:00:00Z")))
        val agent = object : Agent by sample {
            override suspend fun openMedia(item: MediaRef) = MediaBytes(Buffer().apply { write(halves) })
        }
        val clock = DemoClock(Instant.parse("2026-10-12T12:00:00Z"))
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val post = PostState(agent, Sample.friends, clock, DesktopPlatform().photoSources)
        val thumbnail = post.thumbnail(MediaRef(MediaId(ByteString.of(1)), Kind.KIND_PHOTO, ByteString.of(2)), cover = 700)
        assertEquals(1100 to 700, assertNotNull(thumbnail).let { it.width to it.height })
    }

    @Test
    fun anAnimatedAvifShowsItsFirstFrameAsAStill() {
        withFile(resource("animated.avif")) { file ->
            val image = assertNotNull(ffmpegPhoto(file))
            assertEquals(64 to 48, image.width to image.height)
            val center = java.awt.Color(image.getRGB(32, 24))
            assertTrue(center.red > 200 && center.blue < 60, "first frame is red, got $center")
        }
    }

    private fun phoneGridDeclaring(side: Int): ByteArray {
        val bytes = javaClass.getResourceAsStream("/photos/phone-grid.avif")!!.use { it.readBytes() }
        fun patch(pattern: ByteArray, with: ByteArray) {
            val at = (0..bytes.size - pattern.size).single { start -> pattern.indices.all { bytes[start + it] == pattern[it] } }
            with.copyInto(bytes, at)
        }
        fun be(value: Int, size: Int) = ByteArray(size) { (value ushr (8 * (size - 1 - it))).toByte() }
        patch(byteArrayOf(0, 0, 2, 3) + be(2048, 2) + be(1365, 2), byteArrayOf(0, 0, 2, 3) + be(side, 2) + be(side, 2))
        patch(be(2048, 4) + be(1365, 4), be(side, 4) + be(side, 4))
        return bytes
    }

    private fun withFile(bytes: ByteArray, block: (File) -> Unit) {
        val file = File.createTempFile("fresence-avif-test-", ".avif")
        try {
            file.writeBytes(bytes)
            block(file)
        } finally {
            file.delete()
        }
    }

    private fun resource(name: String) = javaClass.getResourceAsStream("/photos/$name")!!.use { it.readBytes() }

    private fun allocatedBy(block: () -> Unit): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = threads.getThreadAllocatedBytes(Thread.currentThread().id)
        block()
        return threads.getThreadAllocatedBytes(Thread.currentThread().id) - before
    }

    @Test
    fun anAvifPhotoDecodedFromAFileLeavesNoCopyOfItInTheTempDir() {
        var copies = 0
        withFile(resource("phone-grid.avif")) { file ->
            val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components {
                add(
                    AvifDecoder.Factory {
                        copies++
                        File.createTempFile("fresence-photo-", ".avif")
                    },
                )
            }.build()
            runBlocking { assertIs<SuccessResult>(loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(file).build())) }
        }
        assertEquals(0, copies, "the decoder copied a file it could read in place")
    }

    @Test
    fun anAvifEncodeAndDecodeRemoveTheirWorkFilesFromTheCacheDir() {
        val dir = tempDir("avif-work").toFile()
        val made = mutableListOf<File>()
        val workFile = { File.createTempFile("photo-", ".avif", dir).also { made += it } }
        val avif = Surface.makeRasterN32Premul(64, 48).use { surface ->
            surface.canvas.clear(Color.RED)
            surface.makeImageSnapshot().use { ffmpegAvif(it, workFile) }
        }
        assertEquals(1, made.size, "the encode did not take its work file from the given place")
        assertNotNull(decodedImage(avif, workFile))
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components { add(AvifDecoder.Factory(workFile)) }.build()
        try {
            runBlocking { assertIs<SuccessResult>(loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(avif).build())) }
        } finally {
            loader.shutdown()
        }
        assertEquals(3, made.size, "a decode of bytes did not take its work file from the given place")
        assertEquals(emptyList(), made.filter { it.exists() }, "photo work files were left behind")
        val default = photoScratchFile()
        default.delete()
        assertEquals(userCacheDir().resolve(APP_DIR).toFile(), default.parentFile.parentFile, "photo work files leave the app cache")
    }

    @Test
    fun greyAndSkinTonePatchesComeBackFromAnAvifWithin3PerChannel() {
        val patches = listOf(0xFF808080.toInt(), 0xFFE0AC8C.toInt(), 0xFF8D5524.toInt())
        val avif = Surface.makeRasterN32Premul(64 * patches.size, 64).use { surface ->
            patches.forEachIndexed { index, color ->
                surface.canvas.drawRect(Rect.makeXYWH(index * 64f, 0f, 64f, 64f), Paint().apply { this.color = color })
            }
            surface.makeImageSnapshot().use(::ffmpegAvif)
        }
        withFile(avif) { file ->
            val decoded = assertNotNull(ffmpegPhoto(file))
            val drifts = patches.mapIndexed { index, color ->
                val back = decoded.getRGB(index * 64 + 32, 32)
                listOf(16, 8, 0).maxOf { shift -> abs((back shr shift and 0xFF) - (color shr shift and 0xFF)) }
            }
            assertTrue(drifts.all { it <= 3 }, "patch drift per channel $drifts")
        }
    }

    private class RawPicture(val primaries: Int, val transfer: Int, val matrix: Int, val range: Int, val luma: Int)

    private fun rawPicture(avif: ByteArray, x: Int, y: Int): RawPicture {
        quietFfmpeg
        val file = File.createTempFile("fresence-avif-raw-", ".avif").apply { writeBytes(avif) }
        val context = AVFormatContext(null)
        val packet = avcodec.av_packet_alloc()
        val frame = avutil.av_frame_alloc()
        try {
            assertTrue(avformat.avformat_open_input(context, file.path, null, null as AVDictionary?) >= 0)
            assertTrue(avformat.avformat_find_stream_info(context, null as PointerPointer<*>?) >= 0)
            val parameters = context.streams(0).codecpar()
            val codec = avcodec.avcodec_find_decoder_by_name("libaom-av1")
            val decoder = avcodec.avcodec_alloc_context3(codec)
            try {
                avcodec.avcodec_parameters_to_context(decoder, parameters)
                assertTrue(avcodec.avcodec_open2(decoder, codec, null as AVDictionary?) >= 0)
                assertTrue(avformat.av_read_frame(context, packet) >= 0)
                avcodec.avcodec_send_packet(decoder, packet)
                avcodec.avcodec_send_packet(decoder, null as AVPacket?)
                assertTrue(avcodec.avcodec_receive_frame(decoder, frame) >= 0)
            } finally {
                avcodec.avcodec_free_context(decoder)
            }
            val luma = frame.data(0).get(y.toLong() * frame.linesize(0) + x).toInt() and 0xFF
            return RawPicture(parameters.color_primaries(), parameters.color_trc(), parameters.color_space(), parameters.color_range(), luma)
        } finally {
            avutil.av_frame_free(frame)
            avcodec.av_packet_free(packet)
            avformat.avformat_close_input(context)
            file.delete()
        }
    }

    @Test
    fun anAvifWeEncodeDeclaresItsColoursAndTheLumaMatchesTheDeclaration() {
        val red = Surface.makeRasterN32Premul(64, 64).use { surface ->
            surface.canvas.clear(Color.RED)
            surface.makeImageSnapshot().use(::ffmpegAvif)
        }
        val picture = rawPicture(red, 32, 32)
        assertEquals(
            listOf(avutil.AVCOL_PRI_BT709, avutil.AVCOL_TRC_IEC61966_2_1, avutil.AVCOL_SPC_BT709, avutil.AVCOL_RANGE_JPEG),
            listOf(picture.primaries, picture.transfer, picture.matrix, picture.range),
            "the file does not name its primaries, transfer, matrix and range",
        )
        val bt709FullRangeLuma = (0.2126 * 255).toInt()
        assertTrue(abs(picture.luma - bt709FullRangeLuma) <= 2, "red has luma ${picture.luma}, BT.709 full range gives $bt709FullRangeLuma")
    }

    @Test
    fun theAv1PhotoDecoderIsNamedAndNotLeftToRegistrationOrder() {
        quietFfmpeg
        assertEquals("libaom-av1", photoDecoder(avcodec.AV_CODEC_ID_AV1)?.name()?.string)
    }

    @Test
    fun aFourMegabyteHeicIsRefusedWithoutBeingReadWhole() {
        var read = 0L
        val counting = object : ForwardingSource(Buffer().write(resource("tiled.heic") + ByteArray(4 * MIB.toInt()))) {
            override fun read(sink: Buffer, byteCount: Long) = super.read(sink, byteCount).also { if (it > 0) read += it }
        }
        val fetched = SourceFetchResult(ImageSource(counting.buffer(), FileSystem.SYSTEM), null, DataSource.DISK)
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).build()
        try {
            assertNull(AvifDecoder.Factory().create(fetched, Options(PlatformContext.INSTANCE), loader))
        } finally {
            loader.shutdown()
        }
        assertTrue(read < 64 * 1024, "refusing a HEIC read $read bytes of it")
    }

    @Test
    fun photoWorkFilesLeftByACrashAreSweptAtStartup() {
        val dir = Files.createTempDirectory("fresence-scratch-test").toFile()
        try {
            val stale = listOf("photo-1.avif", "photo-2.avif").map { dir.resolve(it).apply { writeBytes(byteArrayOf(1)) } }
            val foreign = dir.resolve("notes.txt").apply { writeBytes(byteArrayOf(1)) }
            assertEquals(2, sweepPhotoScratch(dir))
            assertEquals(emptyList(), stale.filter { it.exists() }, "stale photo work files survived the sweep")
            assertTrue(foreign.exists(), "the sweep removed a file that is not a photo work file")
            assertEquals(0, sweepPhotoScratch(File(dir, "missing")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun anAvifDeclaring16000By16000IsRefusedBeforeACanvasIsAllocated() {
        val bytes = phoneGridDeclaring(16000)
        withFile(bytes) { file ->
            assertEquals(16000 to 16000, photoFormat(bytes)?.let { it.width to it.height })
            val failure = assertFailsWith<IOException> { ffmpegPhoto(file) }
            assertEquals("photo_too_large", failure.message)
        }
    }

    @Test
    fun aTinyAvifDeclaringAHugeCanvasIsRefusedWithoutAllocatingIt() {
        withFile(resource("phone-grid.avif")) { warm -> assertNotNull(ffmpegPhoto(warm)) }
        val bytes = phoneGridDeclaring(8192)
        withFile(bytes) { file ->
            assertEquals(8192 to 8192, photoFormat(bytes)?.let { it.width to it.height })
            val allocated = allocatedBy {
                val failure = assertFailsWith<IOException> { ffmpegPhoto(file) }
                assertEquals("photo_too_large", failure.message)
            }
            assertTrue(allocated < 8 * MIB, "refusing it allocated $allocated bytes")
        }
    }

    @Test
    fun aSmallRequestForATiledAvifNeverHoldsTheFullCanvas() {
        withFile(resource("phone-grid.avif")) { file ->
            assertNotNull(ffmpegPhoto(file))
            var small: BufferedImage? = null
            val allocated = allocatedBy { small = ffmpegPhoto(file) { _, _ -> 0.1 } }
            val shown = assertNotNull(small)
            assertEquals(205 to 137, shown.width to shown.height)
            assertTrue(allocated < 3 * MIB, "a 205 px decode allocated $allocated bytes")
        }
    }

    @Test
    fun aSampledTiledPhotoStillShowsWholeAndUpright() {
        withFile(resource("tiled.heic")) { file ->
            val tiled = assertNotNull(ffmpegPhoto(file) { _, _ -> 0.25 })
            assertEquals(275 to 175, tiled.width to tiled.height)
            assertTrue(tiled.isRed(tiled.width / 4, tiled.height / 2) && tiled.isBlue(tiled.width * 3 / 4, tiled.height / 2))
            val gaps = (0 until tiled.width).filter { x -> java.awt.Color(tiled.getRGB(x, tiled.height / 2)).run { red + green + blue < 150 } }
            assertEquals(emptyList(), gaps, "dark columns between scaled tiles")
        }
        withFile(resource("turned.heic")) { file ->
            val turned = assertNotNull(
                ffmpegPhoto(file) { width, height ->
                    assertEquals(700 to 1100, width to height)
                    0.25
                },
            )
            assertEquals(175 to 275, turned.width to turned.height)
            assertTrue(turned.isRed(turned.width / 2, turned.height / 4) && turned.isBlue(turned.width / 2, turned.height * 3 / 4))
        }
    }

    private fun BufferedImage.isRed(x: Int, y: Int) = java.awt.Color(getRGB(x, y)).run { red > 200 && blue < 60 }

    private fun BufferedImage.isBlue(x: Int, y: Int) = java.awt.Color(getRGB(x, y)).run { blue > 200 && red < 60 }

    @Test
    fun anAvifPhotoInASmallTileIsDecodedAtTheTileSize() = runBlocking {
        val file = File.createTempFile("fresence-avif-test-", ".avif")
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components { add(AvifDecoder.Factory()) }.build()
        try {
            file.writeBytes(javaClass.getResourceAsStream("/photos/halves.avif")!!.use { it.readBytes() })
            val request = ImageRequest.Builder(PlatformContext.INSTANCE).data(file).size(200, 200).scale(Scale.FILL).build()
            val result = assertIs<SuccessResult>(loader.execute(request))
            assertEquals(314 to 200, result.image.width to result.image.height)
        } finally {
            loader.shutdown()
            file.delete()
        }
    }

    @Test
    fun anAvifPhotoShowsThroughCoil() = runBlocking {
        val file = File.createTempFile("fresence-avif-test-", ".avif")
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components { add(AvifDecoder.Factory()) }.build()
        try {
            file.writeBytes(javaClass.getResourceAsStream("/photos/halves.avif")!!.use { it.readBytes() })
            val result = assertIs<SuccessResult>(loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(file).build()))
            val image = result.image
            assertEquals(1100 to 700, image.width to image.height)
            Bitmap().use { pixels ->
                pixels.allocN32Pixels(image.width, image.height)
                Canvas(pixels).use { image.draw(it) }
                assertTrue(Color.getR(pixels.getColor(275, 350)) > 200)
                assertTrue(Color.getB(pixels.getColor(825, 350)) > 200)
            }
        } finally {
            loader.shutdown()
            file.delete()
        }
    }
}
