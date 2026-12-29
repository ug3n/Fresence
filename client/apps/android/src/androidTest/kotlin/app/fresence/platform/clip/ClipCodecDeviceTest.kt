package app.fresence.platform.clip

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.media3.common.MimeTypes
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fresence.client.runtime.Logger
import app.fresence.platform.log.TAG
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.feedback.logBody
import app.fresence.ui.room.clip.CLIP_VIDEO_BITRATE
import app.fresence.ui.room.clip.clipSize
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration

private object LogcatLog : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        Log.i(TAG, logBody(event, fields, cause, dev = true))
    }

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        Log.w(TAG, logBody(event, fields, cause, dev = true))
    }

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        Log.e(TAG, logBody(event, fields, cause, dev = true))
    }
}

private val WholeClip = ClipCut(Duration.ZERO, Duration.INFINITE)

// The app reads no /data/local/tmp and the test run uninstalls it, so clips pass through the shell both ways:
// adb push sources into SHELL_SOURCES, adb pull the encoded clips from SHELL_OUT.
private const val SHELL_SOURCES = "/data/local/tmp/clip-sources"
private const val SHELL_OUT = "/data/local/tmp/clip-out"

// CameraX Quality.HD at 4:3 is 960x720 or 1024x768 by phone; the clip is its centre square.
private val CAMERA_HD_SIDES = 720..768

@RunWith(AndroidJUnit4::class)
class ClipCodecDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val work = File(context.cacheDir, "clip-codec").apply { mkdirs() }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    private fun sources(): List<File> {
        val names = shell("ls $SHELL_SOURCES").lines().filter { it.endsWith(".mp4") }
        assumeTrue("no mp4 in $SHELL_SOURCES", names.isNotEmpty())
        return names.map { name ->
            File(work, name).also { file ->
                ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("cat $SHELL_SOURCES/$name")).use { input ->
                    file.outputStream().use(input::copyTo)
                }
            }
        }
    }

    private fun handOut(clip: File) {
        shell("mkdir -p $SHELL_OUT")
        val (_, input) = instrumentation.uiAutomation.executeShellCommandRw("cp /dev/stdin $SHELL_OUT/${clip.name}")
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { clip.inputStream().copyTo(it) }
    }

    @Test
    fun aGalleryClipComesOutInThePhonesClipCodecAt720() = runBlocking {
        val maker = GalleryClipMaker(context, LogcatLog)
        for (source in sources()) {
            val video = checkNotNull(maker.open(Uri.fromFile(source).toString())) { "unreadable $source" }
            val sent = File(work, "${source.nameWithoutExtension}-gallery.mp4")
            maker.make(video, WholeClip, {}) { File(it).copyTo(sent, overwrite = true) }
            handOut(sent)

            assertEquals(clipVideoMime(LogcatLog) to clipSize(video.width to video.height), sent.videoTrack())
        }
    }

    @Test
    fun joinedPartsKeepTheirTotalLengthAndAnAudioTrack() = runBlocking {
        val parts = sources().take(3).let { found -> List(3) { found[it % found.size] } }
        val target = File(work, "joined.mp4")
        val marks = joinClips(context, parts, target, CLIP_VIDEO_BITRATE, clipVideoMime(LogcatLog))
        handOut(target)

        val expectedUs = parts.sumOf { it.durationUs() }
        assertEquals(parts.size - 1, marks.size)
        assertEquals(expectedUs / 1000.0, target.durationUs() / 1000.0, JOIN_TOLERANCE_MS)
        assertEquals(parts.take(marks.size).runningFold(0L) { at, part -> at + part.durationUs() }.drop(1), marks)
        assertTrue("no audio track", target.trackKinds().contains("audio"))
    }

    @Test
    fun aJoinOfPartsWithAmrSoundEnds() = runBlocking {
        val part = File(work, "amr-part.3gp")
        instrumentation.context.assets.open(part.name).use { input -> part.outputStream().use(input::copyTo) }
        val target = File(work, "joined-amr.mp4")

        for (count in 2..6) {
            val parts = List(count) { part }
            joinClips(context, parts, target, CLIP_VIDEO_BITRATE, clipVideoMime(LogcatLog))

            assertEquals("$count parts", parts.sumOf { it.durationUs() } / 1000.0, target.durationUs() / 1000.0, JOIN_TOLERANCE_MS)
        }
    }

    @Test
    fun theLastRecordedClipIsAnHdSquareInThePhonesClipCodec() {
        val clip = File(context.cacheDir, "outgoing").listFiles { file -> file.name.startsWith("clip") }.orEmpty().maxByOrNull { it.lastModified() }
        assumeTrue("no recorded clip in the app cache", clip != null)
        handOut(clip!!)

        val (mime, size) = clip.videoTrack()
        assertEquals(clipVideoMime(LogcatLog), mime)
        assertEquals(size.first, size.second)
        assertTrue("side ${size.first}", size.first in CAMERA_HD_SIDES)
    }

    @Test
    fun bothClipCodecsEncodeTheSameSource() = runBlocking {
        assumeTrue("no HEVC encoder", clipVideoMime(LogcatLog) == MimeTypes.VIDEO_H265)
        for (source in sources()) {
            for (mime in listOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265)) {
                val target = File(work, "${source.nameWithoutExtension}-${mime.substringAfter('/')}.mp4")
                transcodeClip(context, Uri.fromFile(source), target, WholeClip, CLIP_VIDEO_BITRATE, mime)
                handOut(target)

                assertEquals(mime, target.videoTrack().first)
            }
        }
    }
}

private const val JOIN_TOLERANCE_MS = 150.0

private fun File.durationUs(): Long {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(path)
        return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() * 1000L
    } finally {
        retriever.release()
    }
}

private fun File.trackKinds(): List<String> {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(path)
        return (0 until extractor.trackCount).map { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().substringBefore('/') }
    } finally {
        extractor.release()
    }
}

private fun File.videoTrack(): Pair<String, Pair<Int, Int>> {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(path)
        val format = (0 until extractor.trackCount).map(extractor::getTrackFormat).first { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
        val width = format.getInteger(MediaFormat.KEY_WIDTH)
        val height = format.getInteger(MediaFormat.KEY_HEIGHT)
        val sideways = format.getInteger(MediaFormat.KEY_ROTATION, 0) % 180 != 0
        return format.getString(MediaFormat.KEY_MIME)!! to (if (sideways) height to width else width to height)
    } finally {
        extractor.release()
    }
}
