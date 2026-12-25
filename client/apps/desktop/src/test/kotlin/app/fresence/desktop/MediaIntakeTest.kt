package app.fresence.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostLayer
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runDesktopComposeUiTest
import com.sun.net.httpserver.HttpServer
import fresence.media.v1.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import okhttp3.OkHttpClient
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class MediaIntakeTest {
    @AfterTest
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private val dir = tempDir("fresence-intake").toFile()
    private val intake = MediaIntake(LogReports { Clock.System.now() }, "test", OkHttpClient())

    @Test
    fun aCopiedVideoFileIsTakenAsAVideo() {
        val video = File(dir, "trip.MP4").apply { writeText("") }

        assertEquals(Intake.Found(TakenMedia.Video(video.absolutePath)), intake.read(IntakeWay.PASTE) { files(video) })
    }

    @Test
    fun aPhotoWinsOverAVideoCopiedWithIt() {
        val video = File(dir, "trip.mp4").apply { writeText("") }
        val photo = File(dir, "cat.jpg").apply { writeBytes(JPEG) }

        assertEquals(Intake.Found(TakenMedia.Photo(photo.absolutePath)), intake.read(IntakeWay.DROP) { files(video, photo) })
    }

    @Test
    fun aDroppedDocumentIsTurnedDownInTheWindow() = runBlocking {
        val platform = DesktopPlatform()
        val notes = File(dir, "notes.txt").apply { writeText("") }

        WindowMediaIntake(platform, LogReports { Clock.System.now() }, this).drop(files(notes))

        assertEquals(TakenMedia.Rejected(Res.string.flyout_drop_not_photo), platform.mediaPicker.taken.first())
    }

    @Test
    fun aTextFileChosenInThePickerIsTurnedDownAsNotMediaInsteadOfAnUnreadableVideo() {
        val notes = File(dir, "notes.txt").apply { writeText("hello") }

        assertEquals(TakenMedia.Rejected(Res.string.flyout_drop_not_photo), pickedMedia(notes))
    }

    @Test
    fun aVideoChosenInThePickerIsTakenAsAVideoAndAPhotoByItsHeader() {
        val video = File(dir, "trip.mov").apply { writeText("") }
        val photo = File(dir, "cat.dat").apply { writeBytes(JPEG) }

        assertEquals(TakenMedia.Video(video.absolutePath), pickedMedia(video))
        assertEquals(TakenMedia.Photo(photo.absolutePath), pickedMedia(photo))
    }

    @Test
    fun aFileDroppedOnTheMainWindowIsNotIgnored() = runDesktopComposeUiTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val platform = DesktopPlatform()
        val clock = DemoClock(Instant.parse("2026-10-12T12:00:00Z"))
        val agent = SampleAgent(clock)
        val photo = File(dir, "cat.jpg").apply { writeBytes(JPEG) }
        lateinit var post: PostState
        setContent {
            MaterialTheme {
                val actions = rememberCoroutineScope()
                val runner = rememberRunner(actions)
                post = remember { PostState(agent, Sample.friends, clock, null) }
                val outbox = remember { OutboxState(agent) }
                val now = remember { mutableStateOf(clock.now()) }
                CompositionLocalProvider(
                    LocalNow provides now,
                    LocalZone provides TimeZone.UTC,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                ) {
                    Box(Modifier.size(400.dp, 300.dp)) { PostLayer(post, outbox, null, platform, desktop = true) }
                }
            }
        }
        waitForIdle()

        val intakeScope = CheckedScope()
        try {
            WindowMediaIntake(platform, LogReports { Clock.System.now() }, intakeScope).drop(files(photo))

            waitUntil(timeoutMillis = 5_000) { post.ui.pending != null }
            assertEquals(Kind.KIND_PHOTO, post.ui.pending?.kind)
        } finally {
            intakeScope.finish()
        }
    }

    @Test
    fun copiedTextIsNotTakenAsMedia() {
        assertEquals(Intake.Missing, intake.read(IntakeWay.PASTE) { StringSelection("hello") })
    }

    @Test
    fun aCancelledLinkedDownloadStopsInsteadOfBeingRejected() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/slow.jpg") { exchange ->
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
                exchange.sendResponseHeaders(200, JPEG.size.toLong())
                exchange.responseBody.use { it.write(JPEG) }
            }
            start()
        }
        try {
            val linked = Intake.Linked(listOf(URI("http://127.0.0.1:${server.address.port}/slow.jpg")), listOf("text/html"))
            var finished = false
            val job = launch(Dispatchers.Default) {
                intake.download(IntakeWay.DROP, linked)
                finished = true
            }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            job.cancel()
            release.countDown()
            job.join()
            assertFalse(finished)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    private fun files(vararg files: File) = object : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
        override fun getTransferData(flavor: DataFlavor): Any = files.toList()
    }

    private companion object {
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
    }
}
