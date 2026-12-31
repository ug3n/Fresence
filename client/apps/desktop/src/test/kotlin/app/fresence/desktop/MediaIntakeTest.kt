package app.fresence.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.media.PostRequest
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import app.fresence.ui.resources.flyout_paste_empty
import app.fresence.ui.resources.picture_unreadable
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runDesktopComposeUiTest
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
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
    private val fieldReports = LogReports { Instant.parse("2026-10-12T12:00:00Z") }

    @Test
    fun aCopiedVideoFileIsTakenAsAVideo() {
        val video = File(dir, "trip.MP4").apply { writeText("") }

        assertEquals(Intake.Found(TakenMedia.Video(video.absolutePath)), intake.read(IntakeWay.PASTE) { files(video) })
    }

    @Test
    fun aPhotoAndAVideoCopiedTogetherBothWaitInTheirOrder() {
        val video = File(dir, "trip.mp4").apply { writeText("") }
        val photo = File(dir, "cat.jpg").apply { writeBytes(JPEG) }

        val first = TakenMedia.Video(video.absolutePath, inLine = true)
        val second = TakenMedia.Photo(photo.absolutePath, inLine = true)
        assertEquals(Intake.Found(first, listOf(second)), intake.read(IntakeWay.DROP) { files(video, photo) })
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
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            CompositionLocalProvider(LocalTileMotion provides false) {
                Shell(state, platform, actions, computer = true, clock = clock)
            }
        }
        waitForIdle()
        onNodeWithText("Send").assertDoesNotExist()

        val intakeScope = CheckedScope()
        try {
            WindowMediaIntake(platform, LogReports { Clock.System.now() }, intakeScope).drop(files(photo))

            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Send").fetchSemanticsNodes().isNotEmpty() }
        } finally {
            intakeScope.finish()
        }
    }

    @Test
    fun filesDroppedTogetherOpenOneAfterAnotherAndNoneVanishes() = runDesktopComposeUiTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val platform = DesktopPlatform()
        val agent = SampleAgent(DemoClock(Instant.parse("2026-10-12T12:00:00Z")))
        lateinit var state: AppState
        setContent {
            val actions = rememberCoroutineScope()
            state = remember { AppState(agent, "test", actions) {} }
            val runner = rememberRunner(actions)
            LaunchedEffect(Unit) { state.collectPosts(emptyFlow(), platform.mediaPicker, runner) }
        }
        waitForIdle()
        val pair = listOf(TakenMedia.Photo("same.jpg", inLine = true), TakenMedia.Video("clip.mp4", inLine = true))
        val files = List(10) { pair[it % 2] }

        files.forEach(platform::take)
        waitForIdle()

        val opened = mutableListOf<TakenMedia>()
        while (state.posting != null) {
            opened += (state.posting as PostRequest.Share).media
            runOnIdle { state.posts.handled(state.posting!!) }
        }
        assertEquals(files, opened)
    }

    @Test
    fun aDropGoesToTheOpenAskFieldAndToAPostOnceTheFieldIsGone() = runBlocking {
        val platform = DesktopPlatform()
        val window = WindowMediaIntake(platform, fieldReports, this)
        val first = File(dir, "first.jpg").apply { writeBytes(JPEG) }
        val second = File(dir, "second.jpg").apply { writeBytes(JPEG) }
        val field = mutableListOf<TakenMedia>()

        val leaveOld = platform.mediaPicker.claim { error("replaced by the next field") }
        val leave = platform.mediaPicker.claim { field += it }
        leaveOld()
        window.drop(files(first))
        leave()
        window.drop(files(second))

        assertEquals(listOf<TakenMedia>(TakenMedia.Photo(first.absolutePath)), field)
        assertEquals(TakenMedia.Photo(second.absolutePath), platform.mediaPicker.taken.first())
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun aPasteInTheWindowGoesToTheOpenAskField() = runBlocking {
        val photo = File(dir, "cat.jpg").apply { writeBytes(JPEG) }
        val platform = DesktopPlatform(clipboard = { files(photo) })
        val field = mutableListOf<TakenMedia>()
        platform.mediaPicker.claim { field += it }

        val pasted = KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true)
        assertTrue(WindowMediaIntake(platform, fieldReports, this).paste(pasted))

        assertEquals(listOf<TakenMedia>(TakenMedia.Photo(photo.absolutePath)), field)
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun aCopiedFileThatIsNoPicturePastedOnTheWindowSaysSoInTheOpenAskField() = runBlocking {
        var copied: Transferable = files(File(dir, "notes.txt").apply { writeText("hello") })
        val platform = DesktopPlatform(clipboard = { copied })
        val window = WindowMediaIntake(platform, fieldReports, this)
        val pasted = KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true)
        assertFalse(window.paste(pasted), "with no field the paste stays quiet")

        val field = mutableListOf<TakenMedia>()
        platform.mediaPicker.claim { field += it }
        assertTrue(window.paste(pasted))
        copied = StringSelection("hello")
        assertFalse(window.paste(pasted), "plain text is not a picture that failed")

        assertEquals(listOf<TakenMedia>(TakenMedia.Rejected(Res.string.flyout_paste_empty)), field)
    }

    @Test
    fun theTrayFlyoutStillPostsWhileTheAskFieldIsOpen() = runDesktopComposeUiTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val platform = DesktopPlatform()
        platform.mediaPicker.claim { error("the flyout is not the window") }
        val agent = SampleAgent(DemoClock(Instant.parse("2026-10-12T12:00:00Z")))
        val request = PostRequest.Share(TakenMedia.Photo("flyout.jpg"))
        lateinit var state: AppState
        setContent {
            val actions = rememberCoroutineScope()
            state = remember { AppState(agent, "test", actions) {} }
            val runner = rememberRunner(actions)
            LaunchedEffect(Unit) { state.collectPosts(flowOf(request), platform.mediaPicker, runner) }
        }
        waitForIdle()

        assertEquals(request, state.posting)
    }

    @Test
    fun releaseToAddIsNotOfferedForTextAFolderOrATextFile() {
        val text = File(dir, "notes.txt").apply { writeText("hello") }
        val photo = File(dir, "cat.jpg").apply { writeBytes(JPEG) }

        assertFalse(mayAdd(StringSelection("selected")))
        assertFalse(mayAdd(files(text)))
        assertFalse(mayAdd(files(dir)))
        assertTrue(mayAdd(files(text, photo)))
    }

    private fun bmp(name: String) = File(dir, name).apply { ImageIO.write(BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "bmp", this) }

    @Test
    fun aDroppedPhotoIsConvertedAfterTheDropReturnsAndALaterDropStaysBehindIt() = runBlocking {
        val platform = DesktopPlatform()
        val window = WindowMediaIntake(platform, fieldReports, this)
        val later = File(dir, "later.jpg").apply { writeBytes(JPEG) }
        val taken = mutableListOf<TakenMedia>()
        platform.mediaPicker.claim { taken += it }

        window.drop(files(bmp("first.bmp"), bmp("second.bmp")))
        window.drop(files(later))
        assertEquals(emptyList(), taken, "the window waited for the conversion")
        coroutineContext[Job]!!.children.toList().joinAll()

        assertEquals(listOf(true, true, false), taken.map { (it as TakenMedia.Photo).inLine })
        assertEquals(TakenMedia.Photo(later.absolutePath), taken.last())
    }

    @Test
    fun filesOfWhichNoneCouldBeConvertedAreTurnedDownOnce() = runBlocking {
        val platform = DesktopPlatform()
        val taken = mutableListOf<TakenMedia>()
        platform.mediaPicker.claim { taken += it }
        val broken = listOf("a.bmp", "b.heic").map { File(dir, it).apply { writeText("broken") } }

        WindowMediaIntake(platform, fieldReports, this).drop(files(*broken.toTypedArray()))
        coroutineContext[Job]!!.children.toList().joinAll()

        assertEquals(listOf<TakenMedia>(TakenMedia.Rejected(Res.string.flyout_drop_not_photo)), taken)
    }

    @Test
    fun aFileThatCannotBeAddedKeepsItsPlaceInTheLine() {
        val text = File(dir, "notes.txt").apply { writeText("hello") }
        val photo = File(dir, "cat.jpg").apply { writeBytes(JPEG) }
        val video = File(dir, "clip.mp4").apply { writeText("x") }

        val line = mediaLineOf(files(video, text, photo, photo))

        val refused = TakenMedia.Rejected(Res.string.flyout_drop_not_photo)
        val taken = TakenMedia.Photo(photo.absolutePath, inLine = true)
        assertEquals(listOf(TakenMedia.Video(video.absolutePath, inLine = true), refused, taken, taken), line)
    }

    @Test
    fun theDropOverlayIsNotHiddenUnderAnOpenDialog() = runDesktopComposeUiTest {
        var hovering by mutableStateOf(false)
        var pressed = 0
        var dismissed = 0
        val escape = DirectNavigationEventInput()
        setContent {
            val back = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
            remember(back) { back.addInput(escape) }
            Box(Modifier.fillMaxSize()) {
                Dialog(onDismissRequest = { dismissed++ }) {
                    Column {
                        BasicTextField(rememberTextFieldState("typed"), Modifier.testTag("field"))
                        Text("Press", Modifier.clickable { pressed++ })
                        Box(Modifier.size(40.dp).background(Color.Black).testTag("ink"))
                    }
                }
                DropOverlayLayer(hovering)
            }
        }
        onNodeWithTag("field").requestFocus()
        hovering = true
        waitForIdle()

        val ink = onNodeWithTag("ink").fetchSemanticsNode().boundsInRoot.center
        val drawn = onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()
        assertTrue(drawn[ink.x.toInt(), ink.y.toInt()].red > 0.3f, "the dialog is drawn over the drop overlay")
        onAllNodes(isRoot()).onLast().assert(hasAnyDescendant(hasText("Release to add")))
        onNodeWithTag("field").assertIsFocused().assertTextEquals("typed")
        onNodeWithText("Press").performClick()
        runOnIdle { escape.backCompleted() }
        waitForIdle()
        assertEquals(1, pressed)
        assertEquals(1, dismissed)

        hovering = false
        waitForIdle()

        onNodeWithText("Release to add").assertDoesNotExist()
    }

    @Test
    fun copiedTextIsNotTakenAsMedia() {
        assertEquals(Intake.Missing(Res.string.flyout_paste_empty), intake.read(IntakeWay.PASTE) { StringSelection("hello") })
    }

    @Test
    fun aDropCutShortByTheJdkIsFetchedByItsLinkOrSaysItCannotBeRead() {
        val png = DataFlavor("image/png;class=java.io.InputStream")
        val links = DataFlavor("text/uri-list;class=java.lang.String")
        val cut = ByteArray(4_000_000)

        val linked = intake.read(IntakeWay.DROP) { Copied(png to cut.inputStream(), links to "https://example.org/poster.png") }
        assertEquals(listOf(URI("https://example.org/poster.png")), (linked as Intake.Linked).links)
        assertEquals(Intake.Missing(Res.string.picture_unreadable), intake.read(IntakeWay.DROP) { Copied(png to cut.inputStream()) })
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

    @Test
    fun ctrlVInTheFieldTakesCopiedFilesAndALonePictureAndLeavesTextToTheTextField() {
        val photo = File(dir, "cat.jpg").apply { writeBytes(JPEG) }
        val notes = File(dir, "notes.txt").apply { writeText("hello") }
        val refused = TakenMedia.Rejected(Res.string.flyout_paste_empty)

        assertEquals(null, fieldPaste(StringSelection("hello")))
        assertEquals(null, fieldPaste(Copied()))
        assertEquals(listOf<TakenMedia>(TakenMedia.Photo(photo.absolutePath)), fieldPaste(files(photo)))
        assertEquals(listOf<TakenMedia>(refused), fieldPaste(files(notes)))
        assertTrue(fieldPaste(Copied(DataFlavor.imageFlavor to picture()))!!.single() is TakenMedia.Photo)

        val both = Copied(DataFlavor.stringFlavor to "cat", DataFlavor.imageFlavor to picture())
        assertEquals(null, fieldPaste(both))
        assertEquals(emptyList<DataFlavor>(), both.fetched, "a text paste must not wait for the picture")
    }

    @Test
    fun aPasteTheFieldTookComesBackEvenWhenReadingTheClipboardThrows() {
        val gone = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)

            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor

            override fun getTransferData(flavor: DataFlavor): Any = throw IOException("owner_gone")
        }

        assertEquals(listOf<TakenMedia>(TakenMedia.Rejected(Res.string.picture_unreadable)), fieldPaste(gone))
    }

    @Test
    fun aPasteTheFieldTookComesBackEvenWhenReadingItRunsOutOfMemory() {
        val huge = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)

            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor

            override fun getTransferData(flavor: DataFlavor): Any = throw OutOfMemoryError("picture")
        }
        val job = SupervisorJob()
        val ui = CoroutineScope(job + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        val brought = mutableListOf<TakenMedia>()

        assertTrue(DesktopPlatform(clipboard = { huge }, ui = ui).mediaPicker.paste { brought += it })
        runBlocking { job.children.toList().joinAll() }

        assertEquals(listOf<TakenMedia>(TakenMedia.Rejected(Res.string.picture_unreadable)), brought)
    }

    @Test
    fun listingWhatIsOnTheClipboardDoesNotFetchIt() {
        val copied = Copied(DataFlavor.stringFlavor to "cat", DataFlavor.imageFlavor to picture())
        val contents = OnDemandContents(Clipboard("test").apply { setContents(copied, null) })

        assertTrue(contents.isDataFlavorSupported(DataFlavor.imageFlavor))
        assertEquals(2, contents.transferDataFlavors.size)
        assertEquals(emptyList<DataFlavor>(), copied.fetched)
        assertEquals("cat", contents.getTransferData(DataFlavor.stringFlavor))
    }

    private fun fieldPaste(copied: Transferable): List<TakenMedia>? {
        val brought = mutableListOf<TakenMedia>()
        val takes = runBlocking { DesktopPlatform(clipboard = { copied }, ui = this).mediaPicker.paste { brought += it } }
        return brought.takeIf { takes }
    }

    private fun picture() = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)

    private class Copied(vararg data: Pair<DataFlavor, Any>) : Transferable {
        private val data = data.toMap()
        val fetched = mutableListOf<DataFlavor>()

        override fun getTransferDataFlavors() = data.keys.toTypedArray()

        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in data

        override fun getTransferData(flavor: DataFlavor): Any = data.getValue(flavor).also { fetched += flavor }
    }

    private fun files(vararg files: File) = droppedFiles(files.toList())

    private companion object {
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
    }
}
